/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.api;

import java.util.Date;
import java.util.Optional;
import java.util.function.Supplier;
import org.apache.fineract.core.service.OperatorUtils;
import org.apache.fineract.utils.DateUtil;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mapping.PropertyReferenceException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Checks the query parameters of the list endpoints. They accepted bad input silently or with a 500: an unparseable
 * date was dropped (the query ran unfiltered), a lower-case sort direction or an unknown sort field was a 500, and
 * {@code size} had no upper bound (PHEE-504). Each now answers 400, naming the parameter.
 */
final class QueryParams {

    /** The largest page a list endpoint returns. The payment status check's default page is this size. */
    static final int MAX_PAGE_SIZE = 10_000;

    static final String DATE_PATTERN = "yyyy-MM-dd HH:mm:ss";

    private QueryParams() {}

    static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** "ASC" or "DESC", in any case. */
    static Sort.Direction direction(String name, String value) {
        Optional<Sort.Direction> direction = Sort.Direction.fromOptionalString(value);
        return direction.orElseThrow(() -> badRequest(name + " must be ASC or DESC"));
    }

    static PageRequest page(int page, int size, Sort sort) {
        if (page < 0) {
            throw badRequest("page must be 0 or more");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw badRequest("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return PageRequest.of(page, size, sort);
    }

    /**
     * A date parameter, given as {@value #DATE_PATTERN} in the interface time zone, as a UTC instant; null if absent.
     */
    static Date utcDate(String name, String value, DateUtil dateUtil) {
        if (value == null) {
            return null;
        }
        try {
            // the same conversion and parse as before (DateUtil, then OperatorUtils.dateFormat()); a failure was logged
            // and the filter dropped
            return OperatorUtils.dateFormat().parse(dateUtil.getUTCFormat(value));
        } catch (Exception e) {
            throw badRequest(name + " must be a date as " + DATE_PATTERN);
        }
    }

    /** Runs the query; an unknown sort field is a 400, not a 500. */
    static <T> T query(String sortParameter, Supplier<T> query) {
        try {
            return query.get();
        } catch (PropertyReferenceException e) {
            throw badRequest(sortParameter + " names no field: " + e.getPropertyName());
        }
    }
}
