package com.packmeter.web.dto;

import java.util.List;

public record BillingResponse(
        String requestId,
        Long accountId,
        String status,
        long estimatedQty,
        Long finalQty,
        long affectedQty,
        List<SplitView> splits
) {
}
