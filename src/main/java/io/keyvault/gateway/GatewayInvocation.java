package io.keyvault.gateway;

import java.util.Map;

/**
 * Immutable description of an inbound gateway call, assembled by the controller.
 */
public record GatewayInvocation(
        Protocol protocol,
        String authorization,
        byte[] body,
        String method,
        String endpoint,
        String clientIp,
        String providerCode,
        String proxyPath,
        Map<String, String> inboundHeaders
) {
    public enum Protocol {
        CHAT_COMPLETIONS,
        MESSAGES,
        PROXY
    }
}
