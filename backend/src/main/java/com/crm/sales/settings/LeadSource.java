package com.crm.sales.settings;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Where a lead came from (Website, Referral, ...), for "which channel brings clients" reports. */
@Entity
@Table(name = "lead_sources")
public class LeadSource extends Choice {

    protected LeadSource() {
    }

    public LeadSource(String name, int position) {
        super(name, position);
    }
}
