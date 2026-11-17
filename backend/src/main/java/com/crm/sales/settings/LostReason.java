package com.crm.sales.settings;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Why a deal was lost (Price too high, ...). A fixed list, not free text, so it can be reported on. */
@Entity
@Table(name = "lost_reasons")
public class LostReason extends Choice {

    protected LostReason() {
    }

    public LostReason(String name, int position) {
        super(name, position);
    }
}
