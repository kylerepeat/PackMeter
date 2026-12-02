package com.packmeter.web;

import com.packmeter.service.AccountService;
import com.packmeter.service.QueryService;
import com.packmeter.web.dto.CreateAccountRequest;
import com.packmeter.web.dto.CreatePackageRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class AccountController {

    private final AccountService accountService;
    private final QueryService queryService;

    public AccountController(AccountService accountService, QueryService queryService) {
        this.accountService = accountService;
        this.queryService = queryService;
    }

    @PostMapping("/accounts")
    public Map<String, Object> createAccount(@Valid @RequestBody CreateAccountRequest req) {
        long id = accountService.createAccount(req.accountName());
        return Map.of("accountId", id, "accountName", req.accountName());
    }

    @PostMapping("/packages")
    public Map<String, Object> createPackage(@Valid @RequestBody CreatePackageRequest req) {
        long id = accountService.createPackage(req);
        return Map.of("packageId", id, "accountId", req.accountId(),
                "packageType", req.packageType(), "totalBalance", req.totalBalance());
    }

    @GetMapping("/accounts/{accountId}")
    public QueryService.AccountView account(@PathVariable long accountId) {
        return queryService.account(accountId);
    }

    @GetMapping("/accounts/{accountId}/requests")
    public Object requests(@PathVariable long accountId) {
        return queryService.recentRequests(accountId);
    }

    @GetMapping("/requests/{requestId}")
    public QueryService.RequestView request(@PathVariable String requestId) {
        return queryService.request(requestId);
    }
}
