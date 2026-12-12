package io.keyvault.gateway;

import io.keyvault.common.ApiException;
import io.keyvault.provider.AiModel;
import io.keyvault.provider.AiModelRepository;
import io.keyvault.provider.Provider;
import io.keyvault.token.TokenPrincipal;
import io.keyvault.token.TokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/gateway/v1")
public class GatewayController {

    private static final Set<String> FORWARDED_REQUEST_HEADERS = Set.of(
            "openai-organization", "openai-project", "openai-beta",
            "anthropic-version", "anthropic-beta", "idempotency-key", "x-request-id");

    private final GatewayService gatewayService;
    private final TokenService tokenService;
    private final AiModelRepository modelRepository;

    public GatewayController(GatewayService gatewayService,
                             TokenService tokenService,
                             AiModelRepository modelRepository) {
        this.gatewayService = gatewayService;
        this.tokenService = tokenService;
        this.modelRepository = modelRepository;
    }

    @PostMapping("/chat/completions")
    public ResponseEntity<byte[]> chatCompletions(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody(required = false) byte[] body,
            HttpServletRequest request) {
        return toResponse(gatewayService.handle(new GatewayInvocation(
                GatewayInvocation.Protocol.CHAT_COMPLETIONS, authorization, body, "POST",
                request.getRequestURI(), clientIp(request), null, null, forwardedHeaders(request))));
    }

    @PostMapping("/messages")
    public ResponseEntity<byte[]> messages(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody(required = false) byte[] body,
            HttpServletRequest request) {
        return toResponse(gatewayService.handle(new GatewayInvocation(
                GatewayInvocation.Protocol.MESSAGES, authorization, body, "POST",
                request.getRequestURI(), clientIp(request), null, null, forwardedHeaders(request))));
    }

    @RequestMapping(value = "/{providerCode}/**", method = {
            RequestMethod.POST, RequestMethod.GET, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE})
    public ResponseEntity<byte[]> proxy(
            @org.springframework.web.bind.annotation.PathVariable String providerCode,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody(required = false) byte[] body,
            HttpServletRequest request) {
        String uri = request.getRequestURI();
        String prefix = request.getContextPath() + "/gateway/v1/" + providerCode;
        String path = uri.startsWith(prefix) ? uri.substring(prefix.length()) : "/";
        if (request.getQueryString() != null) {
            path = path + "?" + request.getQueryString();
        }
        return toResponse(gatewayService.handle(new GatewayInvocation(
                GatewayInvocation.Protocol.PROXY, authorization, body, request.getMethod(),
                uri, clientIp(request), providerCode, path, forwardedHeaders(request))));
    }

    @GetMapping("/models")
    public List<ModelView> models(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        TokenPrincipal principal = tokenService.authenticate(authorization);
        return modelRepository.findAllRoutable().stream()
                .filter(m -> principal.token().allowsModel(m.getName()))
                .map(m -> new ModelView(m.getName(), m.getDisplayName(), m.getProvider().getCode(),
                        m.getProvider().getDisplayName(), m.getContextWindow()))
                .toList();
    }

    private ResponseEntity<byte[]> toResponse(GatewayResult result) {
        HttpHeaders headers = new HttpHeaders();
        result.headers().forEach(headers::set);
        String contentType = result.contentType();
        headers.setContentType(contentType == null ? MediaType.APPLICATION_JSON : MediaType.parseMediaType(contentType));
        return ResponseEntity.status(result.status()).headers(headers).body(result.body());
    }

    private Map<String, String> forwardedHeaders(HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : FORWARDED_REQUEST_HEADERS) {
            String value = request.getHeader(name);
            if (value != null && !value.isBlank()) {
                headers.put(name, value);
            }
        }
        return headers;
    }

    private String clientIp(HttpServletRequest request) {
        return request.getRemoteAddr();
    }

    public record ModelView(String id, String name, String provider, String providerName, Integer contextWindow) {
    }
}
