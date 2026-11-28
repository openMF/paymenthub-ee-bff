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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.ArrayList;
import java.util.List;

/**
 * The body of {@code PUT /role/{id}}: only the fields given change. Saving the request body as the whole role set any
 * omitted field to null (PHEE-513).
 */
// a GET body sent back as is (with id and the other read-only fields) is accepted
@JsonIgnoreProperties(ignoreUnknown = true)
public record RoleRequest(String name, String description, Boolean disabled) {

    /** The fields a new role must have ({@code m_role}'s NOT NULL columns), by name, if missing. */
    List<String> missingForCreate() {
        List<String> missing = new ArrayList<>();
        if (name == null || name.isBlank()) {
            missing.add("name");
        }
        if (description == null || description.isBlank()) {
            missing.add("description");
        }
        return missing;
    }
}
