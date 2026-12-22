package com.bulkEmail.middleWare.utility.emailProviders.impl;

import com.bulkEmail.common.exceptions.EmailSendException;
import com.bulkEmail.middleWare.utility.emailProviders.EmailProvider;
import com.bulkEmail.web.dto.SendResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.function.Supplier;

/** Shared HTTP error classification for API-based providers. */
@Slf4j
abstract class HttpApiEmailProvider implements EmailProvider {

    protected SendResult call(Supplier<String> request) {
        long start = System.nanoTime();
        try {
            log.debug("{} HTTP send request starting", name());
            String messageId = request.get();
            log.debug("{} HTTP send OK messageId={} in {} ms", name(), messageId, (System.nanoTime() - start) / 1_000_000);
            return new SendResult(messageId);
        } catch (RestClientResponseException e) {
            HttpStatusCode s = e.getStatusCode();
            boolean permanent = s.is4xxClientError() && s.value() != 429 && s.value() != 408;
            log.debug("{} HTTP send failed status={} permanent={} body={}", name(), s.value(), permanent, e.getResponseBodyAsString());
            throw new EmailSendException(name() + " HTTP " + s.value(), permanent, name() + "_" + s.value(), e);
        } catch (ResourceAccessException e) {
            log.debug("{} unreachable: {}", name(), e.getMessage());
            throw new EmailSendException(name() + " unreachable: " + e.getMessage(), false, name() + "_IO", e);
        }
    }

    protected static RestClient client(String baseUrl) {
        log.debug("Creating HTTP email provider client baseUrl={}", baseUrl);
        return RestClient.builder().baseUrl(baseUrl).build();
    }
}
