package com.packmeter.web.dto;

import com.packmeter.domain.BillingLedger;
import com.packmeter.domain.ResourcePackage;

import java.util.List;
import java.util.Map;

/**
 * One split of a billing operation against a single package.
 */
public record SplitView(
        Long packageId,
        String packageType,
        String action,
        long qty,
        long availableAfter,
        long frozenAfter
) {

    public static List<SplitView> ofLedgers(List<BillingLedger> ledgers,
                                            Map<Long, ResourcePackage> pkgIndex) {
        return ledgers.stream()
                .map(l -> {
                    ResourcePackage p = pkgIndex.get(l.getPackageId());
                    return new SplitView(
                            l.getPackageId(),
                            p == null ? null : p.getPackageType().name(),
                            l.getAction().name(),
                            l.getQty(),
                            l.getAvailableAfter(),
                            l.getFrozenAfter());
                })
                .toList();
    }
}
