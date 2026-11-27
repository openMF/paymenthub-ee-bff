package org.apache.fineract.api;

import org.springframework.http.ResponseEntity;

/** Sends a transfer request to connector-channel ({@code POST /channel/transfer}). */
public interface ChannelTransferClient {

    /**
     * Sends {@code body} as the given tenant.
     *
     * @throws org.springframework.web.client.HttpStatusCodeException if channel answers 4xx or 5xx
     * @throws org.springframework.web.client.ResourceAccessException if channel can't be reached, or doesn't answer
     */
    ResponseEntity<String> postTransfer(String tenantId, String body);
}
