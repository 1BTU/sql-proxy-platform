package com.example.dmdatabaseapi.controller;

import com.example.dmdatabaseapi.entity.ApiResponse;
import com.example.dmdatabaseapi.entity.ProxyRequest;
import com.example.dmdatabaseapi.entity.ProxyView;
import com.example.dmdatabaseapi.service.ProxyService;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpSession;
import com.example.dmdatabaseapi.service.CryptoService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Objects;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 管理端代理配置、测试、发布和令牌管理接口。 */
@RestController
@RequestMapping("/api/admin/proxies")
public class AdminProxyController {
    private final ProxyService proxyService;
    private final CryptoService crypto;
    private final ObjectMapper mapper;
    private static final String PREVIEW_KEY = AdminProxyController.class.getName() + ".preview";
    private record PreviewProof(Long proxyId, Integer version, String digest, Instant expiresAt) {}

    public AdminProxyController(ProxyService proxyService, CryptoService crypto, ObjectMapper mapper) {
        this.proxyService = proxyService;
        this.crypto = crypto;
        this.mapper = mapper;
    }

    @GetMapping
    public ApiResponse<List<ProxyView>> list() {
        return ApiResponse.success(proxyService.list());
    }

    @GetMapping("/{id}")
    public ApiResponse<ProxyView> get(@PathVariable long id) {
        return ApiResponse.success(proxyService.get(id));
    }

    @PostMapping
    public ApiResponse<ProxyView> create(@Valid @RequestBody ProxyRequest request, HttpSession session) {
        return ApiResponse.success(applyPreview(null, request, proxyService.create(request), session));
    }

    @PutMapping("/{id}")
    public ApiResponse<ProxyView> update(@PathVariable long id, @Valid @RequestBody ProxyRequest request, HttpSession session) {
        return ApiResponse.success(applyPreview(id, request, proxyService.update(id, request), session));
    }

    @PostMapping("/test-preview")
    public ApiResponse<String> testPreview(@Valid @RequestBody PreviewRequest request, HttpSession session) {
        session.removeAttribute(PREVIEW_KEY);
        Integer version = proxyService.testPreview(request.proxyId(), request.config());
        session.setAttribute(PREVIEW_KEY, new PreviewProof(request.proxyId(), version,
                digest(request.config()), Instant.now().plusSeconds(600)));
        return ApiResponse.success("连接成功，尚未保存；10 分钟内保存相同配置可直接发布");
    }

    private ProxyView applyPreview(Long id, ProxyRequest request, ProxyView saved, HttpSession session) {
        Object value = session.getAttribute(PREVIEW_KEY);
        session.removeAttribute(PREVIEW_KEY);
        if (value instanceof PreviewProof proof && Objects.equals(id, proof.proxyId())
                && Instant.now().isBefore(proof.expiresAt()) && proof.digest().equals(digest(request))
                && saved.configVersion() == (proof.version() == null ? 1 : proof.version() + 1)) {
            return proxyService.acceptPreview(saved.id(), saved.configVersion());
        }
        return saved;
    }

    private String digest(ProxyRequest request) {
        try { return crypto.sha256(mapper.writeValueAsString(request)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalArgumentException("配置格式错误"); }
    }

    public record PreviewRequest(Long proxyId, @jakarta.validation.constraints.NotNull @Valid ProxyRequest config) {}

    @DeleteMapping("/{id}")
    public ApiResponse<String> delete(@PathVariable long id) {
        proxyService.delete(id);
        return ApiResponse.success("代理已删除");
    }

    @PostMapping("/{id}/test")
    public ApiResponse<ProxyView> test(@PathVariable long id) {
        return ApiResponse.success(proxyService.test(id));
    }

    @PostMapping("/{id}/publish")
    public ApiResponse<ProxyService.TokenResult> publish(@PathVariable long id) {
        return ApiResponse.success(proxyService.publish(id));
    }

    @PostMapping("/{id}/unpublish")
    public ApiResponse<ProxyView> unpublish(@PathVariable long id) {
        return ApiResponse.success(proxyService.unpublish(id));
    }

    @GetMapping("/{id}/token")
    public ApiResponse<ProxyService.TokenResult> token(@PathVariable long id) {
        return ApiResponse.success(proxyService.revealToken(id));
    }

    @PostMapping("/{id}/token/regenerate")
    public ApiResponse<ProxyService.TokenResult> regenerate(@PathVariable long id) {
        return ApiResponse.success(proxyService.regenerateToken(id));
    }

    @GetMapping("/{id}/tokens")
    public ApiResponse<List<ProxyService.TokenView>> tokens(@PathVariable long id) {
        return ApiResponse.success(proxyService.listTokens(id));
    }

    @PostMapping("/{id}/tokens")
    public ApiResponse<ProxyService.TokenResult> createToken(@PathVariable long id,
                                                              @RequestBody(required = false) TokenRequest request) {
        return ApiResponse.success(proxyService.createToken(id, request == null ? "" : request.remark()));
    }

    @GetMapping("/{id}/tokens/{tokenId}")
    public ApiResponse<ProxyService.TokenResult> revealToken(@PathVariable long id, @PathVariable long tokenId) {
        return ApiResponse.success(proxyService.revealToken(id, tokenId));
    }

    @PutMapping("/{id}/tokens/{tokenId}")
    public ApiResponse<ProxyService.TokenView> updateToken(@PathVariable long id, @PathVariable long tokenId,
                                                            @RequestBody TokenRequest request) {
        return ApiResponse.success(proxyService.updateTokenRemark(id, tokenId, request.remark()));
    }

    @PostMapping("/{id}/tokens/{tokenId}/regenerate")
    public ApiResponse<ProxyService.TokenResult> regenerateToken(@PathVariable long id, @PathVariable long tokenId) {
        return ApiResponse.success(proxyService.regenerateToken(id, tokenId));
    }

    @DeleteMapping("/{id}/tokens/{tokenId}")
    public ApiResponse<String> revokeToken(@PathVariable long id, @PathVariable long tokenId) {
        proxyService.revokeToken(id, tokenId);
        return ApiResponse.success("Token 已撤销");
    }

    public record TokenRequest(String remark) {
    }

    @PutMapping("/{id}/tokens/{tokenId}/ip-whitelist")
    public ApiResponse<ProxyService.TokenView> updateWhitelist(@PathVariable long id, @PathVariable long tokenId,
                                                               @RequestBody WhitelistRequest request) {
        return ApiResponse.success(proxyService.updateTokenIpWhitelist(id, tokenId, request.allowedIps()));
    }

    public record WhitelistRequest(List<String> allowedIps) {}
}
