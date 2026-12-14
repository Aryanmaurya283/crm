package com.crm.workflow;

import com.crm.workflow.Workflow.Action;
import com.crm.workflow.Workflow.Condition;
import com.crm.workflow.Workflow.Trigger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads and writes rules; conditions and actions are JSON columns. */
@Component
public class WorkflowStore {

    private static final TypeReference<List<Condition>> CONDITIONS = new TypeReference<>() {};
    private static final TypeReference<List<Action>> ACTIONS = new TypeReference<>() {};
    private static final String SELECT = """
            SELECT id, tenant_id, created_by, name, trigger, idle_days, conditions, actions, active FROM workflows""";

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public WorkflowStore(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** The active rules of a company for one trigger: the hot path, run on every deal event. */
    List<Workflow> active(int tenantId, Trigger trigger) {
        return jdbc.query(SELECT + " WHERE tenant_id = ? AND trigger = CAST(? AS workflow_trigger) AND active ORDER BY id",
                (rs, i) -> map(rs), tenantId, trigger.name());
    }

    Optional<Workflow> find(int tenantId, int id) {
        return jdbc.query(SELECT + " WHERE tenant_id = ? AND id = ?", (rs, i) -> map(rs), tenantId, id).stream().findFirst();
    }

    Workflow get(int id) {
        return jdbc.queryForObject(SELECT + " WHERE id = ?", (rs, i) -> map(rs), id);
    }

    String conditionsJson(List<Condition> conditions) {
        return json.writeValueAsString(conditions);
    }

    String actionsJson(List<Action> actions) {
        return json.writeValueAsString(actions);
    }

    String toJson(Object value) {
        return json.writeValueAsString(value);
    }

    List<String> stringList(String value) {
        return value == null ? List.of() : json.readValue(value, new TypeReference<List<String>>() {});
    }

    java.util.Map<String, Object> map(String value) {
        return json.readValue(value, new TypeReference<java.util.Map<String, Object>>() {});
    }

    private Workflow map(ResultSet rs) throws SQLException {
        return new Workflow(rs.getInt("id"), rs.getInt("tenant_id"), rs.getLong("created_by"), rs.getString("name"),
                Trigger.valueOf(rs.getString("trigger")), (Integer) rs.getObject("idle_days"),
                json.readValue(rs.getString("conditions"), CONDITIONS), json.readValue(rs.getString("actions"), ACTIONS),
                rs.getBoolean("active"));
    }
}
