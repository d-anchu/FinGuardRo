package com.finguard.compliance.api;

import com.finguard.compliance.aml.AmlAlertService;
import com.finguard.compliance.aml.RescreeningJob;
import com.finguard.compliance.aml.WatchlistService;
import com.finguard.compliance.core.ListType;
import com.finguard.compliance.infra.Actors;
import com.finguard.compliance.infra.ComplianceException;
import com.finguard.compliance.infra.ComplianceRestController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** AML back-office: alert queue, investigation, watchlist management. */
@ComplianceRestController
@RequestMapping("/api/admin/aml")
public class AmlAdminController {

    public record NoteRequest(String note) {}
    public record ResolveRequest(String resolution, String note) {}
    public record WatchlistEntryRequest(String listType, String name, List<String> aliases, LocalDate dateOfBirth,
                                        String country, String source, String category, String detail) {}

    private final AmlAlertService alerts;
    private final WatchlistService watchlist;
    private final RescreeningJob rescreen;

    public AmlAdminController(AmlAlertService alerts, WatchlistService watchlist, RescreeningJob rescreen) {
        this.alerts = alerts; this.watchlist = watchlist; this.rescreen = rescreen;
    }

    // ---- alerts / investigation
    @GetMapping("/alerts")
    public List<Map<String, Object>> list(@RequestParam(required = false) String status) { return alerts.list(status); }

    @GetMapping("/alerts/{id}")
    public Map<String, Object> detail(@PathVariable UUID id) { return alerts.detail(id); }

    @PostMapping("/alerts/{id}/start")
    public Map<String, String> start(Authentication a, @PathVariable UUID id) {
        alerts.start(id, Actors.actor(a));
        return Map.of("status", "INVESTIGATING");
    }

    @PostMapping("/alerts/{id}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    public void note(Authentication a, @PathVariable UUID id, @RequestBody NoteRequest b) {
        alerts.addNote(id, Actors.actor(a), b.note());
    }

    @PostMapping("/alerts/{id}/escalate")
    public Map<String, String> escalate(Authentication a, @PathVariable UUID id, @RequestBody(required = false) NoteRequest b) {
        alerts.escalate(id, Actors.actor(a), b == null ? null : b.note());
        return Map.of("status", "ESCALATED");
    }

    @PostMapping("/alerts/{id}/resolve")
    public Map<String, String> resolve(Authentication a, @PathVariable UUID id, @RequestBody ResolveRequest b) {
        alerts.resolve(id, Actors.actor(a), b.resolution(), b.note());
        return Map.of("status", "RESOLVED");
    }

    // ---- watchlist
    @GetMapping("/watchlist/count")
    public Map<String, Long> count() { return Map.of("activeEntries", watchlist.count()); }

    @PostMapping("/watchlist")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, UUID> add(@RequestBody WatchlistEntryRequest r) {
        ListType type;
        try { type = ListType.valueOf(r.listType().trim().toUpperCase()); }
        catch (RuntimeException e) { throw ComplianceException.bad("INVALID_LIST_TYPE", "listType must be SANCTIONS, PEP or ADVERSE_MEDIA"); }
        return Map.of("id", watchlist.add(type, r.name(), r.aliases(), r.dateOfBirth(), r.country(), r.source(), r.category(), r.detail()));
    }

    @PostMapping(value = "/watchlist/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> importCsv(@RequestParam("file") MultipartFile file,
                                         @RequestParam(defaultValue = "IMPORT") String source) throws IOException {
        int n = watchlist.importCsv(file.getInputStream(), source);
        return Map.of("imported", n, "customersNewlyFlagged", rescreen.rescreenApproved());
    }

    @DeleteMapping("/watchlist/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID id) { watchlist.deactivate(id); }

    @PostMapping("/rescreen")
    public Map<String, Integer> rescreenNow() { return Map.of("customersNewlyFlagged", rescreen.rescreenApproved()); }
}
