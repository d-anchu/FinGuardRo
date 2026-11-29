package com.finguard.payment;

import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.time.Instant;
import java.util.Enumeration;
import java.util.Map;

@RestController
@RequestMapping({"/api/mockpay", "/api/payments/mock"})
public class MockGatewayController {

    private final PaymentService paymentService;

    public MockGatewayController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    public record MockPaySummary(
        String reference,
        BigDecimal amountInr,
        String currency,
        String purpose,
        String status,
        Instant expiresAt,
        boolean isDemo,
        String badge
    ) {}

    @GetMapping("/{token}")
    public MockPaySummary getSummary(@PathVariable String token) {
        Payment p = paymentService.findValidMockToken(token);
        return new MockPaySummary(
            p.getReference(),
            BigDecimal.valueOf(p.getAmountPaise(), 2),
            p.getCurrency(),
            p.getPurpose(),
            p.getStatus().name(),
            p.getExpiresAt(),
            true,
            "DEMO PAYMENT — NO REAL MONEY"
        );
    }

    @PostMapping("/{token}/approve")
    public PaymentService.PaymentResponse approve(@PathVariable String token) {
        return paymentService.approveMockPayment(token);
    }

    @PostMapping("/{token}/decline")
    public PaymentService.PaymentResponse decline(@PathVariable String token) {
        return paymentService.declineMockPayment(token);
    }

    @GetMapping("/host-info")
    public Map<String, String> hostInfo() {
        return Map.of("lanIp", detectLanIpv4());
    }

    private static String detectLanIpv4() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                if (!iface.isUp() || iface.isLoopback() || iface.isVirtual()) {
                    continue;
                }
                String name = iface.getDisplayName().toLowerCase();
                if (name.contains("wsl") || name.contains("hyper-v") || name.contains("virtual") || name.contains("docker")) {
                    continue;
                }
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}