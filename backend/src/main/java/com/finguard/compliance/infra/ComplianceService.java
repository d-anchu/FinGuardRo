package com.finguard.compliance.infra;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.lang.annotation.*;

/** A Spring service that exists everywhere except the legacy 'mockkyc' profile (which uses MockKycGateway). */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Service
@Profile("!mockkyc")
public @interface ComplianceService {}
