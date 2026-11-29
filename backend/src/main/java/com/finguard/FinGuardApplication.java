package com.finguard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

@SpringBootApplication
@EnableAsync       // Lets blockchain transfers run in the background without freezing the UI
@EnableScheduling  // Runs your 3-second ReceiptPoller and 30-second QR expiry timer
public class FinGuardApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(FinGuardApplication.class, args);
    }
}