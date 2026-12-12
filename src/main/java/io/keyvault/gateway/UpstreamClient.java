package io.keyvault.gateway;

import io.keyvault.common.ApiException;
import io.keyvault.config.AppProperties;
import io.keyvault.provider.Provider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;
import java.util.Set;

@Component
public class UpstreamClient {

    private static final Set<String> FORWARDED_RESPONSE_HEADERS = Set.of(
            "content-type", "openai-processing-ms", "openai-version", "anthropic-ratelimit-requests-remaining",
            "request-id", "x-request-id");

    private final RestClient restClient;

    public UpstreamClient(AppProperties properties, RestClient.Builder builder) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.getGateway().getConnectTimeout().toMillis());
        factory.setReadTimeout((int) properties.getGateway().getReadTimeout().toMillis());
        factory.setOutputStreaming(false);
        this.restClient = builder.requestFactory(factory).build();
    }

    public UpstreamResponse execute(Provider provider, String path, String method, byte[] body,
                                    Map<String, String> headers) {
        String url = provider.normalizedBaseUrl() + (path.startsWith("/") ? path : "/" + path);
        try {
            RestClient.RequestBodySpec spec = restClient.method(org.springframework.http.HttpMethod.valueOf(method))
                    .uri(url)
                    .headers(h -> headers.forEach(h::set));
            RestClient.RequestBodySpec withBody = body == null || body.length == 0
                    ? spec : spec.contentType(MediaType.APPLICATION_JSON).body(body);
            var response = withBody.retrieve().toEntity(byte[].class);
            return new UpstreamResponse(response.getStatusCode().value(),
                    response.getBody(), contentType(response.getHeaders()),
                    flatten(response.getHeaders()));
        } catch (RestClientResponseException ex) {
            return new UpstreamResponse(ex.getStatusCode().value(),
                    ex.getResponseBodyAsByteArray(),
                    ex.getResponseHeaders() == null ? null : ex.getResponseHeaders().getContentType() == null
                            ? null : ex.getResponseHeaders().getContentType().toString(),
                    Map.of());
        } catch (ResourceAccessException ex) {
            throw new ApiException(502, "upstream_unreachable",
                    "Upstream provider could not be reached: " + rootMessage(ex));
        }
    }

    private String contentType(HttpHeaders headers) {
        MediaType type = headers.getContentType();
        return type == null ? null : type.toString();
    }

    private Map<String, String> flatten(HttpHeaders headers) {
        Map<String, String> result = new java.util.HashMap<>();
        headers.forEach((name, values) -> {
            if (FORWARDED_RESPONSE_HEADERS.contains(name.toLowerCase()) && !values.isEmpty()) {
                result.put(name, values.get(0));
            }
        });
        return result;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }
}
