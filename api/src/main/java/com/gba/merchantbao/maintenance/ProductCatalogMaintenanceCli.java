package com.gba.merchantbao.maintenance;

import com.gba.merchantbao.MerchantApplication;
import com.gba.merchantbao.product.sync.ProductCatalogMaintenanceService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Arrays;

public final class ProductCatalogMaintenanceCli {

    private ProductCatalogMaintenanceCli() { }

    public static void main(String[] args) {
        String action = args.length == 0 ? "" : args[0];
        String merchantArgument = Arrays.stream(args).filter(value -> value.startsWith("--merchant="))
                .findFirst().orElse(null);
        boolean repairOnly = Arrays.stream(args).anyMatch("--repair-only"::equals);
        long merchantId;
        try {
            merchantId = merchantArgument == null ? 0
                    : Long.parseLong(merchantArgument.substring("--merchant=".length()));
        } catch (RuntimeException e) {
            System.out.println("STOP: --merchant must be a numeric merchant id");
            System.exit(1);
            return;
        }
        var application = new SpringApplicationBuilder(MerchantApplication.class)
                .properties("server.port=0", "merchant.product.catalog.sync-enabled=false")
                .run(args);
        int exitCode = execute(application, action, merchantId, repairOnly);
        System.exit(SpringApplication.exit(application, () -> exitCode));
    }

    private static int execute(ConfigurableApplicationContext application, String action, long merchantId,
                               boolean repairOnly) {
        try {
            return run(application, action, merchantId, repairOnly);
        } catch (RuntimeException failure) {
            System.out.println("STOP: " + failure);
            return 1;
        }
    }

    private static int run(ConfigurableApplicationContext application, String action, long merchantId,
                           boolean repairOnly) {
        if (merchantId <= 0) {
            System.out.println("usage: ProductCatalogMaintenanceCli verify|backfill|evict-cache --merchant=<id> [--repair-only]");
            return 1;
        }
        var service = application.getBean(ProductCatalogMaintenanceService.class);
        return switch (action) {
            case "verify" -> verify(service, merchantId);
            case "backfill" -> backfill(service, merchantId, repairOnly);
            case "evict-cache" -> evict(service, merchantId);
            default -> {
                System.out.println("usage: ProductCatalogMaintenanceCli verify|backfill|evict-cache --merchant=<id> [--repair-only]");
                yield 1;
            }
        };
    }

    private static int verify(ProductCatalogMaintenanceService service, long merchantId) {
        var report = service.verify(merchantId, 20);
        System.out.println("product catalog verify");
        System.out.println("  merchant   : " + report.merchantId());
        System.out.println("  products   : " + report.scanned());
        System.out.println("  consistent : " + report.consistent());
        System.out.println("  issues     : " + report.issues());
        report.byType().forEach((type, count) -> System.out.println("    " + type + " = " + count));
        for (var issue : report.samples()) {
            System.out.println("    - product " + issue.productId() + " " + issue.type()
                    + " target=" + issue.targetRevision() + " synced=" + issue.syncedRevision()
                    + " doc=" + issue.documentRevision() + " detail=" + issue.detail());
        }
        System.out.println(report.issues() == 0 ? "RESULT: consistent" : "RESULT: repair required");
        return report.issues() == 0 ? 0 : 2;
    }

    private static int backfill(ProductCatalogMaintenanceService service, long merchantId, boolean repairOnly) {
        var report = service.backfill(merchantId, repairOnly);
        System.out.println("product catalog backfill" + (repairOnly ? " (repair only)" : " (rebuild all)"));
        System.out.println("  merchant   : " + report.merchantId());
        System.out.println("  products   : " + report.scanned());
        System.out.println("  repaired   : " + report.repaired());
        System.out.println("  skipped    : " + report.skipped());
        System.out.println("  failed     : " + report.failed());
        report.failures().forEach(failure -> System.out.println("    ! " + failure));
        System.out.println(report.failed() == 0 ? "RESULT: ok" : "RESULT: partial failure");
        return report.failed() == 0 ? 0 : 2;
    }

    private static int evict(ProductCatalogMaintenanceService service, long merchantId) {
        service.evictCache(merchantId);
        System.out.println("product catalog cache invalidated for merchant " + merchantId);
        System.out.println("RESULT: ok");
        return 0;
    }
}
