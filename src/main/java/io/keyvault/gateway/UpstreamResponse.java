package io.keyvault.gateway;

import java.util.Map;

public record UpstreamResponse(int status, byte[] body, String contentType, Map<String, String> headers) {
}
