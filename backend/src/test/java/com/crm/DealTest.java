package com.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;

class DealTest extends SalesTestBase {

    @Test
    void newDealsStartAsALeadInTheCompanysCurrency() throws Exception {
        long acme = account(rep, "Acme");
        post(rep, "/api/v1/deals", "{\"title\":\"50 laptops\",\"amountMinor\":250000000,\"accountId\":%d}".formatted(acme))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stageId").value(stage("Lead")))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.accountName").value("Acme"));

        post(rep, "/api/v1/deals", "{\"title\":\"Nobody\",\"amountMinor\":1}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PARTY_REQUIRED"));
        post(rep, "/api/v1/deals", "{\"title\":\"Already won\",\"amountMinor\":1,\"accountId\":%d,\"stageId\":%d}"
                .formatted(acme, stage("Client")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_STAGE"));
        post(rep, "/api/v1/deals", "{\"title\":\"Negative\",\"amountMinor\":-5,\"accountId\":%d}".formatted(acme))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.amountMinor").exists());
    }

    @Test
    void aContactImpliesTheirCompanyAndCannotContradictIt() throws Exception {
        long acme = account(rep, "Acme");
        long globex = account(rep, "Globex");
        long ravi = contact(rep, "{\"firstName\":\"Ravi\",\"accountId\":%d}".formatted(acme));

        post(rep, "/api/v1/deals", "{\"title\":\"Via Ravi\",\"amountMinor\":1,\"contactId\":%d}".formatted(ravi))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.accountId").value(acme));
        post(rep, "/api/v1/deals", "{\"title\":\"Wrong\",\"amountMinor\":1,\"contactId\":%d,\"accountId\":%d}".formatted(ravi, globex))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("LINK_MISMATCH"));
    }

    @Test
    void winningMakesTheAccountAClientAndReopeningUndoesIt() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);

        move(rep, deal, 0, stage("Prospect")).andExpect(status().isOk());
        move(rep, deal, 1, stage("Client")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WON"))
                .andExpect(jsonPath("$.closedBy").value(priya.getId()))
                .andExpect(jsonPath("$.closedAt").exists());
        get(rep, "/api/v1/accounts/" + acme).andExpect(jsonPath("$.customerSince").exists());
        get(rep, "/api/v1/accounts?client=true").andExpect(jsonPath("$.items[0].name").value("Acme"));

        move(rep, deal, 2, stage("Prospect")).andExpect(status().isOk())
                .andExpect(jsonPath("$.closedAt").doesNotExist()).andExpect(jsonPath("$.closedBy").doesNotExist());
        get(rep, "/api/v1/accounts/" + acme).andExpect(jsonPath("$.customerSince").doesNotExist());

        List<Integer> path = read(get(rep, "/api/v1/deals/" + deal + "/history"), "$[*].toStageId");
        assertThat(path).containsExactly(stage("Lead"), stage("Prospect"), stage("Client"), stage("Prospect"));
        assertThat(countEvents("DEAL_WON")).isEqualTo(1);
        assertThat(countEvents("DEAL_REOPENED")).isEqualTo(1);
    }

    @Test
    void losingNeedsAReasonFromTheCompanysList() throws Exception {
        long deal = deal(rep, "Order", account(rep, "Acme"));
        move(rep, deal, 0, stage("Lost")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LOST_REASON_REQUIRED"));
        post(rep, "/api/v1/deals/" + deal + "/stage", "{\"version\":0,\"stageId\":%d,\"lostReasonId\":%d,\"lostNote\":\"Went with X\"}"
                .formatted(stage("Lost"), lostReason("Price too high")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LOST"))
                .andExpect(jsonPath("$.lostNote").value("Went with X"));
    }

    @Test
    void deletingTheOnlyWonDealMeansTheAccountIsNoLongerAClient() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);
        move(rep, deal, 0, stage("Client")).andExpect(status().isOk());
        delete(rep, "/api/v1/deals/" + deal).andExpect(status().isNoContent());
        get(rep, "/api/v1/accounts/" + acme).andExpect(jsonPath("$.customerSince").doesNotExist());
        post(rep, "/api/v1/deals/" + deal + "/restore", "").andExpect(status().isOk());
        get(rep, "/api/v1/accounts/" + acme).andExpect(jsonPath("$.customerSince").exists());
    }

    @Test
    void theBoardTotalsEachColumnWithinTheCallersScope() throws Exception {
        long acme = account(rep, "Acme");
        deal(rep, "A", acme);
        deal(rep, "B", acme);
        long won = deal(rep, "C", acme);
        move(rep, won, 0, stage("Client"));
        deal(outsider, "Not mine", account(outsider, "Olu Co"));

        var board = get(rep, "/api/v1/deals/board");
        assertThat(IntegrationTest.<List<Integer>>read(board, "$[?(@.stageId == %d)].count".formatted(stage("Lead")))).containsExactly(2);
        assertThat(IntegrationTest.<List<Integer>>read(board, "$[?(@.stageId == %d)].amountMinor".formatted(stage("Client"))))
                .containsExactly(5000000);
        assertThat(IntegrationTest.<List<Integer>>read(get(admin, "/api/v1/deals/board"),
                "$[?(@.stageId == %d)].count".formatted(stage("Lead")))).containsExactly(3);
        get(rep, "/api/v1/deals?status=WON").andExpect(jsonPath("$.items.length()").value(1));
        get(rep, "/api/v1/deals?q=not").andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void theStageChangesOnlyThroughAMove() throws Exception {
        long acme = account(rep, "Acme");
        long deal = deal(rep, "Order", acme);
        put(rep, "/api/v1/deals/" + deal, "{\"version\":0,\"title\":\"Order\",\"amountMinor\":1,\"accountId\":%d,\"stageId\":%d}"
                .formatted(acme, stage("Client")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("USE_MOVE"));
    }

    @Test
    void stagesInUseCannotBeTurnedOffAndOnlyAdminsChangeSettings() throws Exception {
        deal(rep, "Order", account(rep, "Acme"));
        put(manager, "/api/v1/settings/stages/" + stage("Lead"), "{\"name\":\"Lead\",\"probability\":10,\"active\":false}")
                .andExpect(status().isForbidden());
        put(admin, "/api/v1/settings/stages/" + stage("Lead"), "{\"name\":\"Lead\",\"probability\":10,\"active\":false}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STAGE_IN_USE"));
        put(admin, "/api/v1/settings/stages/" + stage("Client"), "{\"name\":\"Client\",\"probability\":100,\"active\":false}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_STAGE_OF_KIND"));

        post(admin, "/api/v1/settings/stages", "{\"name\":\"Negotiation\",\"probability\":70}").andExpect(status().isCreated());
        List<String> board = read(get(rep, "/api/v1/settings"), "$.stages[*].name");
        assertThat(board).containsExactly("Lead", "Prospect", "Negotiation", "Client", "Lost");
    }

    private org.springframework.test.web.servlet.ResultActions move(Session s, long deal, int version, int stageId) throws Exception {
        return post(s, "/api/v1/deals/" + deal + "/stage", "{\"version\":%d,\"stageId\":%d}".formatted(version, stageId));
    }
}
