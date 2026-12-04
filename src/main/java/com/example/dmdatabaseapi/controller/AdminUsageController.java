package com.example.dmdatabaseapi.controller;

import com.example.dmdatabaseapi.entity.ApiResponse;
import com.example.dmdatabaseapi.service.TokenUsageService;
import com.example.dmdatabaseapi.service.IpUsageReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/admin/usage")
public class AdminUsageController {
    private final TokenUsageService usage;
    private final IpUsageReportService ips;
    public AdminUsageController(TokenUsageService usage, IpUsageReportService ips) { this.usage = usage; this.ips = ips; }

    @GetMapping
    public ApiResponse<TokenUsageService.Report> report(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @RequestParam(required = false) Long tokenId) {
        return ApiResponse.success(usage.report(start, end, tokenId));
    }

    @GetMapping("/ips")
    public ApiResponse<IpUsageReportService.Report> ips(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @RequestParam(required = false) Long tokenId, @RequestParam(required = false) String ip,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int pageSize) {
        return ApiResponse.success(ips.report(start, end, tokenId, ip, page, pageSize));
    }
}
