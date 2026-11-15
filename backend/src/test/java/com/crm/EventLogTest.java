package com.crm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The event log is partitioned by month so it can grow for years and still be cheap to query and trim. */
class EventLogTest extends IntegrationTest {

    @Test
    void newEventsLandInTheirMonthsPartitionNotTheDefault() throws Exception {
        login("admin@demo.test");
        String partition = jdbc.queryForObject(
                "SELECT tableoid::regclass::text FROM events WHERE type = 'LOGIN_SUCCEEDED'", String.class);
        assertThat(partition).matches("events_\\d{4}_\\d{2}");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM events_default", Long.class)).isZero();
    }

    @Test
    void partitionsAreCreatedAheadAndOldOnesDropped() {
        jdbc.queryForObject("SELECT ensure_event_partitions(6)", Integer.class);
        List<String> partitions = partitions();
        assertThat(partitions.size()).isGreaterThanOrEqualTo(7);

        jdbc.execute("CREATE TABLE events_2001_01 PARTITION OF events FOR VALUES FROM ('2001-01-01') TO ('2001-02-01')");
        Integer dropped = jdbc.queryForObject("SELECT drop_old_event_partitions(24)", Integer.class);
        assertThat(dropped).isEqualTo(1);
        assertThat(partitions()).doesNotContain("events_2001_01").containsAll(partitions);
    }

    @Test
    void eventRowsStayCompact() throws Exception {
        login("admin@demo.test");
        Integer bytes = jdbc.queryForObject(
                "SELECT pg_column_size(e.*) FROM events e WHERE type = 'LOGIN_SUCCEEDED'", Integer.class);
        assertThat(bytes).isLessThan(100);
    }

    private List<String> partitions() {
        return jdbc.queryForList("""
                SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                WHERE i.inhparent = 'events'::regclass AND c.relname <> 'events_default' ORDER BY 1
                """, String.class);
    }
}
