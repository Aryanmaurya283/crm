package com.crm.web;

import com.crm.domain.LeadSource;
import com.crm.domain.Stage;
import com.crm.repo.ActivityRepository;
import com.crm.repo.ClientRepository;
import com.crm.security.CurrentUser;
import com.crm.service.ClientCsvService;
import com.crm.service.ClientService;
import com.crm.service.StatsService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Spreadsheet in and out. Exports respect the same visibility rules as the screens. */
@RestController
@RequestMapping("/api")
public class CsvController {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final ClientCsvService csv;
    private final ClientRepository clients;
    private final ActivityRepository activities;
    private final StatsService stats;
    private final ZoneId zone;

    public CsvController(ClientCsvService csv, ClientRepository clients, ActivityRepository activities,
                         StatsService stats, ZoneId businessZone) {
        this.csv = csv;
        this.clients = clients;
        this.activities = activities;
        this.stats = stats;
        this.zone = businessZone;
    }

    /** Same filters as the client list; marketing persons only ever export their own clients. */
    @GetMapping("/clients/export.csv")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> exportClients(@AuthenticationPrincipal CurrentUser me,
                                                @RequestParam(required = false) Long ownerId,
                                                @RequestParam(required = false) Stage stage,
                                                @RequestParam(required = false) LeadSource source,
                                                @RequestParam(required = false) String q) {
        Long owner = me.isAdmin() ? ownerId : me.id();
        return file("clients-" + LocalDate.now(zone) + ".csv", csv.exportClients(clients.search(owner, stage, source, ClientService.likePattern(q))));
    }

    @GetMapping("/clients/import-template.csv")
    public ResponseEntity<byte[]> template() {
        return file("pipewise-import-template.csv", csv.importTemplate());
    }

    /** Admins may pass {@code ownerId} as the default owner for rows without an "Owner email". */
    @PostMapping(value = "/clients/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ClientCsvService.ImportResult importClients(@AuthenticationPrincipal CurrentUser me,
                                                       @RequestParam("file") MultipartFile file,
                                                       @RequestParam(required = false) Long ownerId) throws IOException {
        if (file.isEmpty()) {
            throw ApiException.badRequest("Choose a CSV file to import");
        }
        return csv.importClients(me, new String(file.getBytes(), StandardCharsets.UTF_8), ownerId);
    }

    /** Admin-only (see SecurityConfig): every logged activity in the period, optionally for one person. */
    @GetMapping("/admin/reports/activities.csv")
    @Transactional(readOnly = true)
    public ResponseEntity<byte[]> exportActivities(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                   @RequestParam(required = false) Long userId) {
        StatsService.Range range = from == null || to == null ? stats.defaultRange() : new StatsService.Range(from, to);
        byte[] body = csv.exportActivities(activities.findForExport(range.from().atStartOfDay(zone).toInstant(),
                range.to().plusDays(1).atStartOfDay(zone).toInstant(), userId));
        return file("activities-" + range.from() + "-to-" + range.to() + ".csv", body);
    }

    private static ResponseEntity<byte[]> file(String name, byte[] body) {
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .body(body);
    }
}
