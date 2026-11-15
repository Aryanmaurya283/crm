package com.crm.config;

import com.crm.domain.*;
import com.crm.repo.*;
import com.crm.service.Money;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first admin account, and optionally (app.demo-data=true) a few marketing persons with
 * clients, activities and history, so dashboards have something to show. Runs only on an empty database.
 */
@Component
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);
    private static final String DEMO_PASSWORD = "password123";

    private final UserRepository users;
    private final ClientRepository clients;
    private final ActivityRepository activities;
    private final FollowUpRepository followUps;
    private final EventRepository events;
    private final PasswordEncoder passwordEncoder;
    private final ZoneId zone;
    private final JdbcTemplate jdbc;

    @Value("${app.admin.email}") private String adminEmail;
    @Value("${app.admin.password}") private String adminPassword;
    @Value("${app.admin.name}") private String adminName;
    @Value("${app.demo-data}") private boolean demoData;

    private final Random random = new Random(42);
    /** Weighted towards referrals and the website, as in most small businesses. */
    private static final LeadSource[] SOURCES = {LeadSource.REFERRAL, LeadSource.REFERRAL, LeadSource.WEBSITE,
            LeadSource.WEBSITE, LeadSource.WALK_IN, LeadSource.COLD_CALL, LeadSource.SOCIAL_MEDIA, LeadSource.EVENT};

    public DataSeeder(UserRepository users, ClientRepository clients, ActivityRepository activities,
                      FollowUpRepository followUps, EventRepository events, PasswordEncoder passwordEncoder,
                      ZoneId businessZone, JdbcTemplate jdbc) {
        this.zone = businessZone;
        this.jdbc = jdbc;
        this.users = users;
        this.clients = clients;
        this.activities = activities;
        this.followUps = followUps;
        this.events = events;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.count() > 0) {
            return;
        }
        users.save(user(adminName, adminEmail, adminPassword, Role.ADMIN));
        log.info("Created admin account {} (change the password after first login)", adminEmail);
        if (demoData) {
            seedDemo();
            log.info("Seeded demo data; marketing logins use password '{}'", DEMO_PASSWORD);
        }
    }

    private void seedDemo() {
        List<User> team = List.of(
                users.save(user("Priya Sharma", "priya@crm.local", DEMO_PASSWORD, Role.MARKETING)),
                users.save(user("Rahul Verma", "rahul@crm.local", DEMO_PASSWORD, Role.MARKETING)),
                users.save(user("Ananya Iyer", "ananya@crm.local", DEMO_PASSWORD, Role.MARKETING)));

        String[][] companies = {
                {"Rohit Mehta", "Mehta Textiles"}, {"Sneha Kapoor", "Kapoor Foods"}, {"Arjun Nair", "Nair Logistics"},
                {"Kavya Reddy", "Reddy Constructions"}, {"Vikram Singh", "Singh Motors"}, {"Pooja Joshi", "Joshi Pharma"},
                {"Aditya Rao", "Rao Electronics"}, {"Neha Gupta", "Gupta Jewellers"}, {"Karan Malhotra", "Malhotra Realty"},
                {"Isha Desai", "Desai Exports"}, {"Manish Patel", "Patel Agro"}, {"Divya Menon", "Menon Hospitals"},
                {"Sanjay Kulkarni", "Kulkarni Steel"}, {"Ritu Bansal", "Bansal Fashion"}, {"Amit Chopra", "Chopra Software"},
                {"Lakshmi Pillai", "Pillai Spices"}, {"Harsh Agarwal", "Agarwal Paper"}, {"Meera Shah", "Shah Diamonds"},
                {"Nikhil Saxena", "Saxena Travels"}, {"Tanvi Bhatt", "Bhatt Ceramics"}, {"Yash Thakur", "Thakur Dairy"}};
        Stage[] stages = {Stage.LEAD, Stage.LEAD, Stage.PROSPECT, Stage.PROSPECT, Stage.CLIENT, Stage.LEAD, Stage.CLIENT};
        String[] notes = {"Discussed pricing", "Shared brochure", "Wants a demo next week", "Asked for a custom quote",
                "Decision maker is the MD", "Comparing with a competitor", "Very interested, budget approved"};

        for (int i = 0; i < companies.length; i++) {
            User owner = team.get(i % team.size());
            Stage stage = stages[i % stages.length];
            Instant created = daysAgo(10 + random.nextInt(50));

            Client c = new Client();
            c.setName(companies[i][0]);
            c.setCompany(companies[i][1]);
            c.setEmail(companies[i][0].toLowerCase().replace(' ', '.') + "@example.com");
            c.setPhone("+91 98" + (10000000 + random.nextInt(89999999)));
            c.setOwner(owner);
            c.setStage(stage);
            c.setSource(SOURCES[random.nextInt(SOURCES.length)]);
            c.setExpectedValue(BigDecimal.valueOf((2 + random.nextInt(48)) * 25_000L));
            c.setCreatedAt(created);
            c.setNotes("Met through a referral");
            if (stage == Stage.CLIENT) {
                c.setClosedValue(c.getExpectedValue().multiply(BigDecimal.valueOf(9 + random.nextInt(3), 1)).setScale(2));
                c.setConvertedAt(created.plus(Duration.ofDays(3 + random.nextInt(7))));
            }
            clients.save(c);
            event(owner, c, EventType.CLIENT_CREATED, "added lead " + c.getName() + " (" + Money.format(c.getExpectedValue()) + ")", created);
            if (stage != Stage.LEAD) {
                event(owner, c, EventType.STAGE_CHANGED, "moved " + c.getName() + " from Lead to Prospect", created.plus(Duration.ofDays(2)));
            }
            if (stage == Stage.CLIENT) {
                event(owner, c, EventType.STAGE_CHANGED, "moved " + c.getName() + " from Prospect to Client — won "
                        + Money.format(c.getClosedValue()), c.getConvertedAt());
            }

            int activityCount = 2 + random.nextInt(5);
            for (int j = 0; j < activityCount; j++) {
                ActivityType type = ActivityType.values()[random.nextInt(ActivityType.values().length)];
                Activity a = new Activity();
                a.setClient(c);
                a.setUser(owner);
                a.setType(type);
                a.setDescription(notes[random.nextInt(notes.length)]);
                a.setOccurredAt(hoursAgo(1 + random.nextInt(24 * 40)));
                a.setCreatedAt(a.getOccurredAt());
                activities.save(a);
                event(owner, c, EventType.ACTIVITY_LOGGED, "logged " + type.label() + " with " + c.getName() + ": "
                        + a.getDescription(), a.getOccurredAt());
            }

            if (stage != Stage.CLIENT) {
                FollowUp f = new FollowUp();
                f.setClient(c);
                f.setUser(owner);
                f.setTitle(stage == Stage.LEAD ? "Intro call" : "Send revised proposal");
                // Mix of overdue, today and upcoming
                f.setDueAt(Instant.now().plus(Duration.ofHours(random.nextInt(24 * 6) - 48)));
                followUps.save(f);
            }
        }

        LocalDate month = LocalDate.now(zone).withDayOfMonth(1);
        for (User member : team) {
            jdbc.update("INSERT INTO monthly_targets (user_id, month, revenue_target, conversions_target) VALUES (?, ?, ?, ?)",
                    member.getId(), month, BigDecimal.valueOf(500_000L + random.nextInt(4) * 250_000L), 2 + random.nextInt(3));
        }
    }

    private User user(String name, String email, String password, Role role) {
        User u = new User();
        u.setName(name);
        u.setEmail(email.toLowerCase());
        u.changePassword(passwordEncoder.encode(password));
        u.setRole(role);
        return u;
    }

    private void event(User actor, Client client, EventType type, String message, Instant at) {
        Event e = new Event();
        e.setActor(actor);
        e.setClient(client);
        e.setClientName(client.getName());
        e.setType(type);
        e.setMessage(message);
        e.setCreatedAt(at);
        events.save(e);
    }

    private Instant daysAgo(int days) {
        return LocalDate.now(zone).minusDays(days).atTime(10 + days % 8, 15).atZone(zone).toInstant();
    }

    private static Instant hoursAgo(int hours) {
        return Instant.now().minus(Duration.ofHours(hours));
    }
}
