package com.finguard.compliance.aml;

import com.finguard.compliance.infra.ComplianceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;

/** Seeds a small FICTIONAL sample watchlist for local demos (finguard.compliance.seed-sample-watchlist=true). */
@ComplianceService
public class WatchlistBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WatchlistBootstrap.class);

    private final WatchlistService watchlist;

    @Value("${finguard.compliance.seed-sample-watchlist:false}")
    private boolean seed;

    public WatchlistBootstrap(WatchlistService watchlist) { this.watchlist = watchlist; }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!seed || watchlist.count() > 0) return;
        try (var in = new ClassPathResource("compliance/watchlist-sample.csv").getInputStream()) {
            log.warn("Seeding SAMPLE watchlist with {} fictional entries (dev only)", watchlist.importCsv(in, "SAMPLE"));
        }
    }
}
