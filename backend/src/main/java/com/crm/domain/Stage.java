package com.crm.domain;

public enum Stage {
    LEAD("Lead"), PROSPECT("Prospect"), CLIENT("Client");

    private final String label;

    Stage(String label) { this.label = label; }

    public String label() { return label; }
}
