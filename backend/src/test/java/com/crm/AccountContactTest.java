package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AccountContactTest extends SalesTestBase {

    @Test
    void eachRoleSeesOnlyTheRecordsInItsScope() throws Exception {
        long priyas = account(rep, "Priya Corp");
        long olus = account(outsider, "Olu Corp");
        account(manager, "Meera Corp");

        assertThat(names(admin)).containsExactlyInAnyOrder("Priya Corp", "Olu Corp", "Meera Corp");
        assertThat(names(manager)).containsExactlyInAnyOrder("Priya Corp", "Meera Corp");
        assertThat(names(rep)).containsExactly("Priya Corp");

        // Out of scope looks exactly like "does not exist"
        get(rep, "/api/v1/accounts/" + olus).andExpect(status().isNotFound());
        put(rep, "/api/v1/accounts/" + olus, "{\"version\":0,\"name\":\"Mine now\"}").andExpect(status().isNotFound());
        delete(rep, "/api/v1/accounts/" + olus).andExpect(status().isNotFound());
        get(manager, "/api/v1/accounts/" + priyas).andExpect(status().isOk());
    }

    @Test
    void anotherCompanysRecordsAreInvisibleAndCannotBeLinked() throws Exception {
        Session otherAdmin = loginTo("other", "admin@other.test");
        long theirs = account(otherAdmin, "Other Co Client");

        get(admin, "/api/v1/accounts/" + theirs).andExpect(status().isNotFound());
        post(admin, "/api/v1/contacts", "{\"firstName\":\"Spy\",\"accountId\":%d}".formatted(theirs))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_LINK"));
        assertThat(names(admin)).isEmpty();
    }

    @Test
    void theSameCompanyCannotBeAddedTwiceHoweverItsWebsiteIsWritten() throws Exception {
        long acme = id(post(rep, "/api/v1/accounts", "{\"name\":\"Acme\",\"website\":\"https://www.Acme.co.in/about\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.domain").value("acme.co.in")));

        post(rep, "/api/v1/accounts", "{\"name\":\"ACME Pvt Ltd\",\"domain\":\"acme.co.in\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOMAIN_TAKEN"))
                .andExpect(jsonPath("$.existingId").value(acme));
        // Someone who cannot see the existing account is told it exists, but not which one it is
        post(outsider, "/api/v1/accounts", "{\"name\":\"Acme\",\"domain\":\"ACME.co.in\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.existingId").doesNotExist());
        post(rep, "/api/v1/accounts", "{\"name\":\"Bad\",\"domain\":\"not a domain\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_DOMAIN"));
    }

    @Test
    void contactsAreDeduplicatedByEmailAndFoundByPhoneHoweverItIsTyped() throws Exception {
        long acme = account(rep, "Acme");
        contact(rep, "{\"firstName\":\"Ravi\",\"lastName\":\"Kumar\",\"email\":\"Ravi@Acme.in\",\"phone\":\"098765 43210\",\"accountId\":%d}"
                .formatted(acme));

        post(rep, "/api/v1/contacts", "{\"firstName\":\"R\",\"email\":\"ravi@acme.IN\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EMAIL_TAKEN"));
        get(rep, "/api/v1/contacts?phone=98765-43210")
                .andExpect(jsonPath("$.items[0].fullName").value("Ravi Kumar"))
                .andExpect(jsonPath("$.items[0].accountName").value("Acme"));
        get(rep, "/api/v1/contacts?q=kum").andExpect(jsonPath("$.items.length()").value(1));
        get(rep, "/api/v1/search?q=ravi@acme.in").andExpect(jsonPath("$.contacts[0].label").value("Ravi Kumar"));
    }

    @Test
    void updatesNeedTheCurrentVersionAndRecordWhatChanged() throws Exception {
        long id = account(rep, "Acme");
        put(rep, "/api/v1/accounts/" + id, "{\"version\":0,\"name\":\"Acme Ltd\",\"city\":\"Pune\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        put(rep, "/api/v1/accounts/" + id, "{\"version\":0,\"name\":\"Stale edit\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
        put(rep, "/api/v1/accounts/" + id, "{\"name\":\"No version\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VERSION_REQUIRED"));

        String payload = jdbc.queryForObject("SELECT payload::text FROM events WHERE type = 'ACCOUNT_UPDATED'", String.class);
        assertThat(payload).isEqualTo("{\"changes\": {\"city\": [null, \"Pune\"], \"name\": [\"Acme\", \"Acme Ltd\"]}}");
    }

    @Test
    void onlyManagersAndAdminsGiveRecordsToSomeoneElseAndOnlyWithinTheirTeam() throws Exception {
        post(rep, "/api/v1/accounts", "{\"name\":\"For Rahul\",\"ownerId\":%d}".formatted(rahul.getId()))
                .andExpect(status().isForbidden());
        post(manager, "/api/v1/accounts", "{\"name\":\"For Olu\",\"ownerId\":%d}".formatted(olu.getId()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_OWNER"));
        long id = id(post(manager, "/api/v1/accounts", "{\"name\":\"For Rahul\",\"ownerId\":%d}".formatted(rahul.getId()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.ownerId").value(rahul.getId())));

        put(manager, "/api/v1/accounts/" + id, "{\"version\":0,\"name\":\"For Rahul\",\"ownerId\":%d}".formatted(priya.getId()))
                .andExpect(status().isOk());
        assertThat(countEvents("ACCOUNT_REASSIGNED")).isEqualTo(1);
        get(rep, "/api/v1/accounts/" + id).andExpect(status().isOk());
    }

    @Test
    void deletedRecordsGoToTheRecycleBinAndCanBeRestored() throws Exception {
        long acme = account(rep, "Acme");
        long open = deal(rep, "Big order", acme);

        delete(rep, "/api/v1/accounts/" + acme)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HAS_OPEN_DEALS"));
        delete(rep, "/api/v1/deals/" + open).andExpect(status().isNoContent());
        delete(rep, "/api/v1/accounts/" + acme).andExpect(status().isNoContent());

        get(rep, "/api/v1/accounts/" + acme).andExpect(status().isNotFound());
        assertThat(names(rep)).isEmpty();
        get(rep, "/api/v1/accounts?deleted=true").andExpect(jsonPath("$.items[0].name").value("Acme"));
        post(rep, "/api/v1/accounts/" + acme + "/restore", "").andExpect(status().isOk());
        assertThat(names(rep)).containsExactly("Acme");
    }

    @Test
    void pagesDoNotRepeatOrSkipRowsEvenWhenRowsAreAddedWhileScrolling() throws Exception {
        for (int i = 1; i <= 5; i++) {
            account(rep, "Account " + i);
        }
        List<String> seen = new ArrayList<>();
        String cursor = "";
        int pages = 0;
        do {
            var page = get(rep, "/api/v1/accounts?limit=2" + (cursor.isEmpty() ? "" : "&cursor=" + cursor));
            seen.addAll(read(page, "$.items[*].name"));
            String next = read(page, "$.nextCursor");
            cursor = next == null ? null : next;
            if (pages++ == 0) {
                account(rep, "Added while scrolling");
            }
        } while (cursor != null);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).containsExactly("Account 5", "Account 4", "Account 3", "Account 2", "Account 1");
        get(rep, "/api/v1/accounts?cursor=garbage").andExpect(jsonPath("$.code").value("INVALID_CURSOR"));
    }

    private List<String> names(Session s) throws Exception {
        return read(get(s, "/api/v1/accounts"), "$.items[*].name");
    }
}
