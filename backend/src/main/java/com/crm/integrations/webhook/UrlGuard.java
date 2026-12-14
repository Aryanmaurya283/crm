package com.crm.integrations.webhook;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Stops webhooks being turned against our own network (server-side request forgery). A webhook
 * makes the server send a request to any address an admin types, so without this check someone
 * could point one at {@code http://169.254.169.254/} (the EC2 instance metadata service, which hands
 * out the server's AWS credentials), at the database, or at other internal machines.
 *
 * <ul>
 *   <li>HTTPS only: payloads carry customer and revenue data.</li>
 *   <li>The host must resolve only to public addresses: no loopback, private (10/8, 172.16/12,
 *       192.168/16), link-local (169.254/16, which includes the metadata service), carrier-grade NAT,
 *       IPv6 unique-local or multicast addresses.</li>
 *   <li>Checked when the endpoint is saved and again before every delivery (DNS can change), and
 *       redirects are never followed (a redirect could point inside).</li>
 * </ul>
 *
 * <p>{@code app.webhooks.allow-local=true} lifts the rules for development, to test against a
 * receiver on the same machine. The production guard refuses to start with it on.
 */
@Component
public class UrlGuard {

    private final boolean allowLocal;

    public UrlGuard(@Value("${app.webhooks.allow-local:false}") boolean allowLocal) {
        this.allowLocal = allowLocal;
    }

    /** Thrown with a message an admin can act on. */
    public static class UnsafeUrl extends RuntimeException {
        UnsafeUrl(String message) {
            super(message);
        }
    }

    public URI check(String url) {
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw new UnsafeUrl("That is not a valid web address.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !(allowLocal && scheme.equals("http"))) {
            throw new UnsafeUrl("The address must start with https://");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new UnsafeUrl("The address has no host name.");
        }
        if (uri.getUserInfo() != null) {
            throw new UnsafeUrl("Do not put a user name or password in the address; the signature proves it is us.");
        }
        if (allowLocal) {
            return uri;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(uri.getHost());
        } catch (UnknownHostException e) {
            throw new UnsafeUrl("The host " + uri.getHost() + " cannot be found.");
        }
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw new UnsafeUrl("The address points to a private or internal network, which is not allowed.");
            }
        }
        return uri;
    }

    static boolean isPublic(InetAddress a) {
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                || a.isMulticastAddress()) {
            return false;
        }
        byte[] b = a.getAddress();
        if (a instanceof Inet6Address) {
            // fc00::/7 unique-local; ::ffff:a.b.c.d is checked as the IPv4 address it wraps
            if ((b[0] & 0xfe) == 0xfc) {
                return false;
            }
            return true;
        }
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        // 0.0.0.0/8 "this network", 100.64.0.0/10 carrier-grade NAT, 198.18.0.0/15 benchmarking
        return first != 0 && !(first == 100 && second >= 64 && second <= 127) && !(first == 198 && (second == 18 || second == 19));
    }
}
