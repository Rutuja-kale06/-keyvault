package io.keyvault.gateway;

import java.util.Map;

public record GatewayResult(int status, byte[] body, String contentType, Map<String, String> headers) {
}
