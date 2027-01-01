package eu.tenderintel.admin;

import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.boamp.BoampIngestionJobs;
import eu.tenderintel.ingestion.boamp.BoampIngestionService;
import eu.tenderintel.ingestion.bzp.BzpIngestionJobs;
import eu.tenderintel.ingestion.bkms.BkmsIngestionJobs;
import eu.tenderintel.ingestion.bkms.BkmsIngestionService;
import eu.tenderintel.ingestion.iub.IubIngestionJobs;
import eu.tenderintel.ingestion.iub.IubIngestionService;
import eu.tenderintel.ingestion.khmdhs.KhmdhsIngestionJobs;
import eu.tenderintel.ingestion.khmdhs.KhmdhsIngestionService;
import eu.tenderintel.ingestion.rhr.RhrIngestionJobs;
import eu.tenderintel.ingestion.rhr.RhrIngestionService;
import eu.tenderintel.ingestion.placsp.PlacspIngestionJobs;
import eu.tenderintel.ingestion.placsp.PlacspIngestionService;
import eu.tenderintel.ingestion.bzp.BzpIngestionService;

import eu.tenderintel.admin.AdminDtos.AdminUserView;
import eu.tenderintel.admin.AdminDtos.AuditLogView;
import eu.tenderintel.admin.AdminDtos.DataSourceView;
import eu.tenderintel.admin.AdminDtos.EmailOutboxStats;
import eu.tenderintel.admin.AdminDtos.IngestionJobView;
import eu.tenderintel.admin.AdminDtos.JobStarted;
import eu.tenderintel.common.api.PageResponse;
import eu.tenderintel.ingestion.ted.TedIngestionJobs;
import eu.tenderintel.reference.ReferenceImportJobs;
import eu.tenderintel.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Platform administration. URL-level rule (/api/v1/admin/**) plus method-level check – defence in depth. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@Tag(name = "Admin", description = "Panel administratora platformy (PLATFORM_ADMIN)")
@SecurityRequirement(name = "bearer")
class AdminController {

    private final AdminService admin;
    private final ReferenceImportJobs referenceJobs;
    private final TedIngestionJobs tedJobs;
    private final BzpIngestionJobs bzpJobs;
    private final BoampIngestionJobs boampJobs;
    private final PlacspIngestionJobs placspJobs;
    private final BkmsIngestionJobs bkmsJobs;
    private final IubIngestionJobs iubJobs;
    private final KhmdhsIngestionJobs khmdhsJobs;
    private final RhrIngestionJobs rhrJobs;
    private final IngestionJobs ingestionJobs;

    AdminController(AdminService admin, ReferenceImportJobs referenceJobs, TedIngestionJobs tedJobs,
            BzpIngestionJobs bzpJobs, BoampIngestionJobs boampJobs, PlacspIngestionJobs placspJobs, BkmsIngestionJobs bkmsJobs,
            IubIngestionJobs iubJobs, KhmdhsIngestionJobs khmdhsJobs, RhrIngestionJobs rhrJobs,
            IngestionJobs ingestionJobs) {
        this.admin = admin;
        this.referenceJobs = referenceJobs;
        this.tedJobs = tedJobs;
        this.bzpJobs = bzpJobs;
        this.boampJobs = boampJobs;
        this.placspJobs = placspJobs;
        this.bkmsJobs = bkmsJobs;
        this.iubJobs = iubJobs;
        this.khmdhsJobs = khmdhsJobs;
        this.rhrJobs = rhrJobs;
        this.ingestionJobs = ingestionJobs;
    }

    @GetMapping("/users")
    PageResponse<AdminUserView> users(@RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return admin.users(q, page, size);
    }

    @PostMapping("/users/{id}/lock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Zablokowanie konta (unieważnia sesje)")
    void lock(@PathVariable UUID id) {
        admin.lock(id, CurrentUser.id());
    }

    @PostMapping("/users/{id}/unlock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlock(@PathVariable UUID id) {
        admin.unlock(id, CurrentUser.id());
    }

    @GetMapping("/audit-logs")
    PageResponse<AuditLogView> auditLogs(@RequestParam(required = false) String action,
            @RequestParam(required = false) UUID actorUserId,
            @RequestParam(required = false) UUID organizationId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return admin.auditLogs(action, actorUserId, organizationId, page, size);
    }

    @GetMapping("/data-sources")
    List<DataSourceView> dataSources() {
        return admin.dataSources();
    }

    @GetMapping("/ingestion-jobs")
    PageResponse<IngestionJobView> jobs(@RequestParam(required = false) String source,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return admin.jobs(source, page, size);
    }

    @PostMapping("/reference/cpv/import")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import słownika CPV z Urzędu Publikacji UE (zadanie w tle)")
    JobStarted importCpv() {
        return new JobStarted(referenceJobs.startCpvImport("admin", CurrentUser.id()));
    }

    @PostMapping("/reference/exchange-rates/import")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import kursów EBC (domyślnie ostatnie 90 dni)")
    JobStarted importRates(@RequestParam(defaultValue = "true") boolean last90Days) {
        return new JobStarted(referenceJobs.startExchangeRatesImport("admin", CurrentUser.id(), last90Days));
    }

    @PostMapping("/ted/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import ogłoszeń TED z zakresu dat publikacji (zadanie w tle, maks. 31 dni)")
    JobStarted ingestTed(@RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new JobStarted(tedJobs.startWindow(from, to, "admin:" + CurrentUser.id()));
    }

    @PostMapping("/bzp/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import ogłoszeń BZP (e-Zamówienia) z zakresu dat publikacji (zadanie w tle, maks. 31 dni)")
    JobStarted ingestBzp(@RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new JobStarted(bzpJobs.startWindow(from, to, "admin:" + CurrentUser.id()));
    }

    @PostMapping("/boamp/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import ogłoszeń BOAMP (Francja) z zakresu dat publikacji (zadanie w tle, maks. 31 dni)")
    JobStarted ingestBoamp(@RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new JobStarted(boampJobs.startWindow(from, to, "admin:" + CurrentUser.id()));
    }

    @PostMapping("/placsp/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import zmian z kanałów PLACSP (Hiszpania) od ostatniego udanego importu (zadanie w tle)")
    JobStarted ingestPlacsp() {
        return new JobStarted(placspJobs.start("admin:" + CurrentUser.id(), IngestionJobs.Type.BACKFILL));
    }

    @PostMapping("/bkms/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import krajowych ogłoszeń z Bekanntmachungsservice (Niemcy) z zakresu dni (do wczoraj, "
            + "maks. 31 dni, zadanie w tle)")
    JobStarted ingestBkms(@RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new JobStarted(bkmsJobs.startWindow(from, to, "admin:" + CurrentUser.id()));
    }

    @PostMapping("/iub/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import krajowych ogłoszeń z otwartych danych IUB (Łotwa) z zakresu dni (do wczoraj, maks. 31 "
            + "dni, zadanie w tle)")
    JobStarted ingestIub(@RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new JobStarted(iubJobs.startWindow(from, to, "admin:" + CurrentUser.id()));
    }

    @PostMapping("/khmdhs/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import krajowych ogłoszeń i rozstrzygnięć z ΚΗΜΔΗΣ (Grecja) z zakresu dni (do wczoraj, maks. "
            + "31 dni, zadanie w tle)")
    JobStarted ingestKhmdhs(@RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new JobStarted(khmdhsJobs.startWindow(from, to, "admin:" + CurrentUser.id()));
    }

    @PostMapping("/rhr/ingest")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Import ogłoszeń i rozstrzygnięć z estońskiego rejestru zamówień (RHR) z zakresu dni (do "
            + "wczoraj, maks. 62 dni, zadanie w tle)")
    JobStarted ingestRhr(@RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam @org.springframework.format.annotation.DateTimeFormat(
                    iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new JobStarted(rhrJobs.startWindow(from, to, "admin:" + CurrentUser.id()));
    }

    @PostMapping("/ingestion-jobs/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Ponowienie zadania importu (TED, BZP, BOAMP, PLACSP, Bekanntmachungsservice, IUB, ΚΗΜΔΗΣ lub RHR) dla tego samego "
            + "zakresu dat")
    JobStarted retryJob(@PathVariable UUID id) {
        String source = ingestionJobs.sourceOf(id);
        if (BzpIngestionService.SOURCE_CODE.equals(source)) {
            return new JobStarted(bzpJobs.retry(id));
        }
        if (PlacspIngestionService.SOURCE_CODE.equals(source)) {
            // A change log: a new run continues from the last applied change, which covers the failed one.
            return new JobStarted(placspJobs.start("retry:" + id, IngestionJobs.Type.BACKFILL));
        }
        if (BoampIngestionService.SOURCE_CODE.equals(source)) {
            return new JobStarted(boampJobs.retry(id));
        }
        if (BkmsIngestionService.SOURCE_CODE.equals(source)) {
            return new JobStarted(bkmsJobs.retry(id));
        }
        if (IubIngestionService.SOURCE_CODE.equals(source)) {
            return new JobStarted(iubJobs.retry(id));
        }
        if (KhmdhsIngestionService.SOURCE_CODE.equals(source)) {
            return new JobStarted(khmdhsJobs.retry(id));
        }
        if (RhrIngestionService.SOURCE_CODE.equals(source)) {
            return new JobStarted(rhrJobs.retry(id));
        }
        return new JobStarted(tedJobs.retry(id));
    }

    @GetMapping("/email-outbox")
    EmailOutboxStats emailOutbox() {
        return admin.emailOutboxStats();
    }
}
