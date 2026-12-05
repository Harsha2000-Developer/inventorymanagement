package com.ecommerce.inventorymanagement;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

final class ServiceClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).build();
    private final String service;
    private final RestClient rest;

    ServiceClient(String service, String baseUrl) {
        URI uri = URI.create(baseUrl);
        if (uri.getHost() == null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("Invalid base URL for " + service + " service");
        }
        this.service = service;
        var requests = new JdkClientHttpRequestFactory(HTTP);
        requests.setReadTimeout(Duration.ofSeconds(3));
        rest = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
    }

    void requireExists(String path, Object... variables) {
        call(() -> rest.get().uri(path, variables).retrieve().toBodilessEntity(), true);
    }

    private <T> T call(Supplier<T> request, boolean referenceLookup) {
        try {
            return request.get();
        } catch (HttpClientErrorException.NotFound exception) {
            if (referenceLookup) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found in " + service + " service");
            }
            throw unavailable(exception);
        } catch (RestClientException exception) {
            throw unavailable(exception);
        }
    }

    private ResponseStatusException unavailable(RestClientException exception) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Request to " + service + " service failed", exception);
    }
}
