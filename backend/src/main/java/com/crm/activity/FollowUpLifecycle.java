package com.crm.activity;

import com.crm.sales.RecordLifecycle;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Keeps follow-ups in step with the records they are about: deleting a deal cancels its open
 * follow-ups (nobody should get an overdue alert for a deleted deal), and restoring it brings back
 * exactly those. Runs inside the delete's transaction, so both happen or neither does.
 */
@Component
class FollowUpLifecycle {

    private final TaskRepository tasks;

    FollowUpLifecycle(TaskRepository tasks) {
        this.tasks = tasks;
    }

    @EventListener
    void on(RecordLifecycle.Deleted e) {
        switch (e.type()) {
            case ACCOUNT -> tasks.cancelOpenForAccount(e.id(), e.at());
            case CONTACT -> tasks.cancelOpenForContact(e.id(), e.at());
            case DEAL -> tasks.cancelOpenForDeal(e.id(), e.at());
            default -> { }
        }
    }

    @EventListener
    void on(RecordLifecycle.Restored e) {
        switch (e.type()) {
            case ACCOUNT -> tasks.restoreForAccount(e.id(), e.deletedAt());
            case CONTACT -> tasks.restoreForContact(e.id(), e.deletedAt());
            case DEAL -> tasks.restoreForDeal(e.id(), e.deletedAt());
            default -> { }
        }
    }
}
