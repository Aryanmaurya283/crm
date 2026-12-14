package com.crm.workflow;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A rule: when {@link Trigger} happens to a deal, and every {@link Condition} holds, carry out the
 * {@link Action}s in order. Stored as JSON, so rules are data an admin edits, not code.
 *
 * <p>No loops by design: triggers are things people do to deals (create, move, win, lose) or the
 * passing of time, and no action can create a deal or move one between stages. So a rule can
 * never trigger itself or another rule, however rules are combined.
 */
public record Workflow(int id, int tenantId, long createdBy, String name, Trigger trigger, Integer idleDays,
                       List<Condition> conditions, List<Action> actions, boolean active) {

    public enum Trigger {
        DEAL_CREATED, DEAL_STAGE_CHANGED, DEAL_WON, DEAL_LOST, DEAL_IDLE, SLA_BREACHED
    }

    /** What a condition looks at. Fields marked by trigger only make sense for that trigger. */
    public enum Field {
        AMOUNT, STAGE, FROM_STAGE, SOURCE, OWNER, TEAM, LOST_REASON;

        boolean appliesTo(Trigger trigger) {
            return switch (this) {
                case FROM_STAGE -> trigger == Trigger.DEAL_STAGE_CHANGED;
                case LOST_REASON -> trigger == Trigger.DEAL_LOST;
                default -> true;
            };
        }
    }

    public enum Op { AT_LEAST, AT_MOST, IS_ANY_OF, IS_NONE_OF }

    /**
     * AMOUNT uses {@code AT_LEAST}/{@code AT_MOST} with {@code amountMinor} (paise); every other
     * field uses {@code IS_ANY_OF}/{@code IS_NONE_OF} with {@code ids}.
     */
    public record Condition(Field field, Op op, Long amountMinor, List<Long> ids) {}

    public enum ActionType { CREATE_TASK, SEND_EMAIL, ASSIGN_OWNER, ADD_NOTE, SEND_WEBHOOK }

    /** Who a task is for, or who gets an email. MANAGER is the deal owner's team manager. */
    public enum Person { OWNER, MANAGER, ADMINS, USER }

    public enum AssignMode { ROUND_ROBIN, FEWEST_OPEN_DEALS }

    /**
     * One step. Which fields are used depends on the type:
     * <ul>
     *   <li>CREATE_TASK: title, dueInHours (working hours), assignee (OWNER, MANAGER or USER + userId)</li>
     *   <li>SEND_EMAIL: recipients (OWNER, MANAGER, ADMINS), userIds, subject, body. Only to people in
     *       the company: emailing customers needs consent and a sending reputation, so it stays out.</li>
     *   <li>ASSIGN_OWNER: assignMode, userIds (the people to share deals between)</li>
     *   <li>ADD_NOTE: body, written to the deal's timeline</li>
     *   <li>SEND_WEBHOOK: endpointId, an endpoint set up under Integrations</li>
     * </ul>
     * Texts may use placeholders such as {@code {{deal}}} and {@code {{amount}}} ({@link #PLACEHOLDERS}).
     */
    public record Action(ActionType type, String title, Integer dueInHours, Person assignee, Long userId,
                         List<Person> recipients, List<Long> userIds, String subject, String body, AssignMode assignMode,
                         Long endpointId) {}

    public static final Set<String> PLACEHOLDERS = Set.of("deal", "amount", "stage", "previousStage", "owner", "account",
            "contact", "source", "link", "idleDays", "workflow");

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z]+)\\s*}}");

    /** Placeholders in a text that do not exist (typos), so the admin hears about them when saving. */
    static List<String> unknownPlaceholders(String text) {
        if (text == null) {
            return List.of();
        }
        Matcher m = PLACEHOLDER.matcher(text);
        java.util.ArrayList<String> unknown = new java.util.ArrayList<>();
        while (m.find()) {
            if (!PLACEHOLDERS.contains(m.group(1))) {
                unknown.add(m.group(1));
            }
        }
        return unknown;
    }

    /** Replaces {{name}} with its value; unknown names are left as written. */
    static String fill(String text, java.util.Map<String, String> values) {
        if (text == null) {
            return "";
        }
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = values.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(value != null ? value : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }
}
