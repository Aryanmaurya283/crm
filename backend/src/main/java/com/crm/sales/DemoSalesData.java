package com.crm.sales;

import com.crm.activity.ActivityService;
import com.crm.activity.ActivityService.ActivityInput;
import com.crm.activity.ActivityType;
import com.crm.activity.TaskService;
import com.crm.activity.TaskService.TaskInput;
import com.crm.identity.Tenant;
import com.crm.identity.TenantRepository;
import com.crm.identity.User;
import com.crm.identity.UserRepository;
import com.crm.identity.security.CurrentUser;
import com.crm.sales.account.AccountRepository;
import com.crm.sales.account.AccountService;
import com.crm.sales.account.AccountService.AccountInput;
import com.crm.sales.contact.ContactService;
import com.crm.sales.contact.ContactService.ContactInput;
import com.crm.sales.deal.DealService;
import com.crm.sales.deal.DealService.DealInput;
import com.crm.sales.deal.DealService.Move;
import com.crm.sales.settings.LostReasonRepository;
import com.crm.sales.settings.PipelineStage;
import com.crm.sales.settings.StageRepository;
import com.crm.shared.tenancy.TenantContext;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Fills the demo workspace with a believable sales month: companies, people, deals at every
 * stage, logged calls and meetings, and follow-ups (some overdue). Runs after the demo users exist
 * and only while the workspace has no accounts. Goes through the real services, so the demo data
 * obeys every rule and has a matching audit trail.
 */
@Component
@Order(2)
public class DemoSalesData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoSalesData.class);

    private final boolean enabled;
    private final String workspace;
    private final TenantRepository tenants;
    private final UserRepository users;
    private final AccountRepository accountRepository;
    private final StageRepository stages;
    private final LostReasonRepository lostReasons;
    private final AccountService accounts;
    private final ContactService contacts;
    private final DealService deals;
    private final ActivityService activities;
    private final TaskService tasks;
    private final JdbcTemplate jdbc;

    public DemoSalesData(@Value("${app.demo-data}") boolean enabled, @Value("${app.auth.default-workspace}") String workspace,
                         TenantRepository tenants, UserRepository users, AccountRepository accountRepository,
                         StageRepository stages, LostReasonRepository lostReasons, AccountService accounts,
                         ContactService contacts, DealService deals, ActivityService activities, TaskService tasks,
                         JdbcTemplate jdbc) {
        this.enabled = enabled;
        this.workspace = workspace;
        this.tenants = tenants;
        this.users = users;
        this.accountRepository = accountRepository;
        this.stages = stages;
        this.lostReasons = lostReasons;
        this.accounts = accounts;
        this.contacts = contacts;
        this.deals = deals;
        this.activities = activities;
        this.tasks = tasks;
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        Tenant tenant = tenants.findBySlug(workspace).orElse(null);
        if (tenant == null) {
            return;
        }
        TenantContext.runAs(tenant.getId(), () -> {
            if (accountRepository.count() > 0) {
                return;
            }
            seed(tenant.getId());
            log.info("Seeded demo sales data in workspace '{}'", workspace);
        });
    }

    private void seed(int tenantId) {
        Map<String, CurrentUser> people = users.findAll().stream().collect(Collectors.toMap(
                u -> u.getEmail().substring(0, u.getEmail().indexOf('@')),
                u -> as(u, tenantId)));
        CurrentUser priya = people.get("priya");
        CurrentUser rahul = people.get("rahul");
        CurrentUser ananya = people.get("ananya");
        if (priya == null || rahul == null || ananya == null) {
            return;
        }
        Map<String, Integer> stage = stages.findAll().stream().collect(Collectors.toMap(PipelineStage::getName, PipelineStage::getId));
        int priceTooHigh = lostReasons.findAllByOrderByPositionAscNameAsc().get(0).getId();
        Instant now = SalesRecord.now();
        Function<Integer, Instant> daysAgo = d -> now.minus(d, ChronoUnit.DAYS);
        Function<Integer, Instant> inDays = d -> now.plus(d, ChronoUnit.DAYS);

        // Priya (North): a textile maker that became a client, and a hospital chain in negotiation
        long sharma = account(priya, "Sharma Textiles", "sharmatextiles.in", "Manufacturing", "Surat");
        long sunil = contact(priya, "Sunil", "Sharma", "sunil@sharmatextiles.in", "98250 11223", "Managing Director", sharma);
        long sharmaDeal = deal(priya, "ERP rollout, 3 plants", 1_850_000_00L, sharma, sunil, LocalDate.now().minusDays(5));
        move(priya, sharmaDeal, stage.get("Prospect"));
        activity(priya, ActivityType.MEETING, "Plant visit in Surat. They run three plants on spreadsheets; want one system by March.", 90, sharmaDeal, daysAgo.apply(12));
        activity(priya, ActivityType.CALL, "Sunil confirmed budget; asked for a phased payment plan.", 20, sharmaDeal, daysAgo.apply(6));
        move(priya, sharmaDeal, stage.get("Client"));

        long kaveri = account(priya, "Kaveri Hospitals", "kaverihospitals.com", "Healthcare", "Bengaluru");
        long meenakshi = contact(priya, "Meenakshi", "Rao", "meenakshi.rao@kaverihospitals.com", "+91 80 4567 8900", "Head of Procurement", kaveri);
        long kaveriDeal = deal(priya, "Patient CRM for 6 branches", 920_000_00L, kaveri, meenakshi, LocalDate.now().plusDays(20));
        move(priya, kaveriDeal, stage.get("Prospect"));
        activity(priya, ActivityType.EMAIL, "Sent the proposal and the security questionnaire answers.", null, kaveriDeal, daysAgo.apply(3));
        task(priya, "Call Meenakshi about the proposal", daysAgo.apply(1).plus(3, ChronoUnit.HOURS), kaveriDeal);
        task(priya, "Prepare demo for the Kaveri IT team", inDays.apply(2), kaveriDeal);

        // Rahul (North): a food company in early talks, and one deal lost on price
        long indus = account(rahul, "Indus Foods", "indusfoods.co.in", "FMCG", "New Delhi");
        long arjun = contact(rahul, "Arjun", "Mehta", "arjun.mehta@indusfoods.co.in", "99100 22334", "Sales Director", indus);
        long indusDeal = deal(rahul, "Distributor portal", 640_000_00L, indus, arjun, LocalDate.now().plusDays(45));
        activity(rahul, ActivityType.CALL, "Intro call. 400 distributors order over WhatsApp today.", 30, indusDeal, daysAgo.apply(2));
        task(rahul, "Send Indus Foods the case study", now.plus(4, ChronoUnit.HOURS), indusDeal);

        long zenith = account(rahul, "Zenith Realty", "zenithrealty.in", "Real estate", "Gurugram");
        long kabir = contact(rahul, "Kabir", "Malhotra", "kabir@zenithrealty.in", "98111 55667", "Founder", zenith);
        long zenithDeal = deal(rahul, "Lead tracking for site visits", 300_000_00L, zenith, kabir, LocalDate.now().minusDays(10));
        move(rahul, zenithDeal, stage.get("Prospect"));
        deals.move(rahul, zenithDeal, new Move(currentVersion(rahul, zenithDeal), stage.get("Lost"), priceTooHigh,
                "Went with a cheaper local vendor."));

        // Ananya (South): a pharma client buying again, and an individual customer with no company
        long coastal = account(ananya, "Coastal Pharma", "coastalpharma.in", "Pharmaceuticals", "Chennai");
        long lakshmi = contact(ananya, "Lakshmi", "Narayanan", "lakshmi@coastalpharma.in", "94440 33445", "COO", coastal);
        long firstOrder = deal(ananya, "Field-force app, phase 1", 1_200_000_00L, coastal, lakshmi, LocalDate.now().minusDays(30));
        move(ananya, firstOrder, stage.get("Client"));
        long secondOrder = deal(ananya, "Field-force app, phase 2", 780_000_00L, coastal, lakshmi, LocalDate.now().plusDays(30));
        activity(ananya, ActivityType.MEETING, "Quarterly review: phase 1 adoption at 85%. Phase 2 adds Kerala and Karnataka.", 60, secondOrder, daysAgo.apply(1));
        task(ananya, "Share phase 2 pricing with Lakshmi", daysAgo.apply(2), secondOrder);

        long vivek = contact(ananya, "Vivek", "Iyer", "vivek.iyer@gmail.com", "98400 77889", "Independent consultant", null);
        long vivekDeal = deals.create(ananya, new DealInput(null, "Consulting CRM licence", 45_000_00L, null, vivek, null, null, null,
                LocalDate.now().plusDays(7))).id();
        activity(ananya, ActivityType.NOTE, "Prefers WhatsApp over email. Decision this week.", null, vivekDeal, daysAgo.apply(0));

        // This month's targets, so the dashboard has something to measure against
        YearMonth month = YearMonth.now(ZoneId.of(tenants.findById(tenantId).orElseThrow().getTimezone()));
        for (Object[] target : List.of(new Object[] {priya, 2_500_000_00L, 2}, new Object[] {rahul, 1_500_000_00L, 2},
                new Object[] {ananya, 2_000_000_00L, 2})) {
            jdbc.update("INSERT INTO monthly_targets (tenant_id, user_id, month, revenue_minor, deals_won) VALUES (?, ?, ?, ?, ?)",
                    tenantId, ((CurrentUser) target[0]).id(), Date.valueOf(month.atDay(1)), target[1], target[2]);
        }
    }

    private long account(CurrentUser as, String name, String domain, String industry, String city) {
        return accounts.create(as, new AccountInput(null, name, domain, industry, null, "https://" + domain, city, "IN",
                null, null, null)).id();
    }

    private long contact(CurrentUser as, String first, String last, String email, String phone, String title, Long accountId) {
        return contacts.create(as, new ContactInput(null, first, last, email, phone, title, accountId, null, null, null)).id();
    }

    private long deal(CurrentUser as, String title, long amountMinor, long accountId, long contactId, LocalDate expectedClose) {
        return deals.create(as, new DealInput(null, title, amountMinor, accountId, contactId, null, null, null, expectedClose)).id();
    }

    private void move(CurrentUser as, long dealId, int stageId) {
        deals.move(as, dealId, new Move(currentVersion(as, dealId), stageId, null, null));
    }

    private int currentVersion(CurrentUser as, long dealId) {
        return deals.get(as, dealId).version();
    }

    private void activity(CurrentUser as, ActivityType type, String body, Integer minutes, long dealId, Instant when) {
        activities.log(as, new ActivityInput(type, body, when, minutes, null, null, dealId));
    }

    private void task(CurrentUser as, String title, Instant due, long dealId) {
        tasks.create(as, new TaskInput(null, title, due, null, null, null, null, dealId));
    }

    private static CurrentUser as(User u, int tenantId) {
        return new CurrentUser(u.getId(), tenantId, u.getName(), u.getRole(), u.getTeamId());
    }
}
