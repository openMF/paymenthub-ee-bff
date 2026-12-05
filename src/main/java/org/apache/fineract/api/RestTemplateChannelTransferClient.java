package org.apache.fineract.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
class RestTemplateChannelTransferClient implements ChannelTransferClient {

    private final RestTemplate restTemplate;
    private final String transferUrl;

    RestTemplateChannelTransferClient(RestTemplate restTemplate, @Value("${channel-connector.url}") String channelUrl,
            @Value("${channel-connector.transfer-path}") String transferPath) {
        this.restTemplate = restTemplate;
        this.transferUrl = channelUrl + transferPath;
    }

    @Override
    public ResponseEntity<String> postTransfer(String tenantId, String correlationId, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Platform-TenantId", tenantId);
        headers.add("X-CorrelationID", correlationId);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.exchange(transferUrl, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }
}
