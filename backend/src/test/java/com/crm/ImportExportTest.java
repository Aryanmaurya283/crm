package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ImportExportTest extends SalesTestBase {

    private static final String FILE = """
            First Name,Last Name,Email,Mobile,Company,Lead Source
            Ravi,Kumar,ravi@acme.in,098765 43210,Acme,Website
            Sita,,sita@acme.in,,acme,Referral
            ,NoFirst,nofirst@x.in,,,
            Dup,In File,RAVI@acme.in,,,
            Bad,Email,not-an-email,,,
            Odd,Source,odd@x.in,,,Carrier pigeon
            """;

    @Test
    void aDryRunShowsWhatWouldHappenWithoutSavingAnything() throws Exception {
        upload(rep, "/api/v1/imports/contacts?dryRun=true", FILE).andExpect(status().isOk())
                .andExpect(jsonPath("$.rows").value(6))
                .andExpect(jsonPath("$.created").value(2))
                .andExpect(jsonPath("$.duplicates").value(1))
                .andExpect(jsonPath("$.accountsCreated").value(1))
                .andExpect(jsonPath("$.failed").value(3))
                .andExpect(jsonPath("$.errors[0].line").value(4));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM contacts", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts", Long.class)).isZero();
    }

    @Test
    void validRowsAreImportedLinkedToOneCompanyAndExistingContactsAreSkipped() throws Exception {
        contact(rep, "{\"firstName\":\"Already\",\"email\":\"sita@acme.in\"}");
        upload(rep, "/api/v1/imports/contacts", FILE).andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.duplicates").value(2));

        get(rep, "/api/v1/contacts?q=ravi")
                .andExpect(jsonPath("$.items[0].accountName").value("Acme"))
                .andExpect(jsonPath("$.items[0].ownerId").value(priya.getId()));
        get(rep, "/api/v1/contacts?phone=9876543210").andExpect(jsonPath("$.items.length()").value(1));
        assertThat(countEvents("RECORDS_IMPORTED")).isEqualTo(1);
    }

    @Test
    void exportsAreScopedAuditedAndSafeToOpenInExcel() throws Exception {
        contact(rep, "{\"firstName\":\"=HYPERLINK(\\\"http://evil\\\")\",\"lastName\":\"Kumar\"}");
        contact(outsider, "{\"firstName\":\"Not\",\"lastName\":\"Meera's\"}");

        get(rep, "/api/v1/exports/contacts").andExpect(status().isForbidden());
        var response = get(manager, "/api/v1/exports/contacts").andExpect(status().isOk()).andReturn().getResponse();
        String csv = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);

        assertThat(csv).startsWith("\uFEFFID,First name");
        assertThat(csv).contains("'=HYPERLINK").doesNotContain(",=HYPERLINK").doesNotContain("Meera's");
        assertThat(response.getHeader("Content-Disposition")).startsWith("attachment; filename=\"contacts-");
        assertThat(countEvents("RECORDS_EXPORTED")).isEqualTo(1);
    }

    @Test
    void dealAmountsAreExportedAsExactDecimals() throws Exception {
        deal(manager, "Order", account(manager, "Acme"));
        String csv = get(admin, "/api/v1/exports/deals").andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains("Order,50000.00,INR,Lead,OPEN,Acme");
    }
}
