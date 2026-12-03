package com.finguard.compliance.api;

import com.finguard.compliance.core.ApplicantValidator.ApplicantInput;
import com.finguard.compliance.infra.Actors;
import com.finguard.compliance.infra.ComplianceRestController;
import com.finguard.compliance.kyc.KycApplicationService;
import com.finguard.compliance.kyc.KycApplicationService.DocView;
import com.finguard.compliance.kyc.KycApplicationService.StatusView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.UUID;

/** Customer KYC API. Order: PUT application -> POST documents (1..n) -> POST submit -> poll GET status. */
@ComplianceRestController
@RequestMapping("/api/kyc")
public class KycController {

    public record ApplicationRequest(String fullName, LocalDate dateOfBirth, String nationality, String residenceCountry,
                                     String addressLine, String city, String postalCode, String docType, String docNumber) {}

    private final KycApplicationService service;

    public KycController(KycApplicationService service) { this.service = service; }

    @GetMapping("/status")
    public StatusView status(Authentication auth) {
        return service.status(Actors.userId(auth));
    }

    @PutMapping("/application")
    public StatusView save(Authentication auth, @RequestBody ApplicationRequest r) {
        return service.saveApplication(Actors.userId(auth), new ApplicantInput(r.fullName(), r.dateOfBirth(),
            r.nationality(), r.residenceCountry(), r.addressLine(), r.city(), r.postalCode(), r.docType(), r.docNumber()));
    }

    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DocView upload(Authentication auth, @RequestParam("docType") String docType,
                          @RequestParam("file") MultipartFile file) {
        return service.addDocument(Actors.userId(auth), docType, file);
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication auth, @PathVariable UUID id) {
        service.deleteDocument(Actors.userId(auth), id);
    }

    @PostMapping("/submit")
    public StatusView submit(Authentication auth) {
        return service.submit(Actors.userId(auth));
    }
}
