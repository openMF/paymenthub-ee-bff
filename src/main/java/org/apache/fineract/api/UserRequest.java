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
 * The body of {@code POST /user} and {@code PUT /user/{id}}. Every field may be left out: an update changes only the
 * fields given, so an omitted flag no longer becomes {@code false} and the office, staff and roles are kept. The
 * password is changed only when one is given; it was re-encoded on every update before, so a round-tripped body stored
 * a hash of the hash and locked the user out (PHEE-513).
 */
// a GET body sent back as is (with id and the other read-only fields) is accepted
@JsonIgnoreProperties(ignoreUnknown = true)
public record UserRequest(String username, String email, String firstname, String lastname, String password, Boolean enabled,
        Boolean accountNonExpired, Boolean accountNonLocked, Boolean credentialsNonExpired, Boolean firstTimeLoginRemaining,
        Boolean passwordNeverExpires) {

    boolean hasPassword() {
        return password != null && !password.isBlank();
    }

    /** The required fields that were given but blank; an update leaves an omitted field as it is. */
    List<String> blankRequiredFields() {
        List<String> blank = new ArrayList<>();
        addIfBlank(blank, "username", username);
        addIfBlank(blank, "email", email);
        addIfBlank(blank, "firstname", firstname);
        addIfBlank(blank, "lastname", lastname);
        return blank;
    }

    private static void addIfBlank(List<String> blank, String name, String value) {
        if (value != null && value.isBlank()) {
            blank.add(name);
        }
    }

    /** The fields a new user must have (the {@code m_appuser} columns that are NOT NULL), by name, if missing. */
    List<String> missingForCreate() {
        List<String> missing = new ArrayList<>();
        if (username == null || username.isBlank()) {
            missing.add("username");
        }
        if (!hasPassword()) {
            missing.add("password");
        }
        if (email == null || email.isBlank()) {
            missing.add("email");
        }
        if (firstname == null || firstname.isBlank()) {
            missing.add("firstname");
        }
        if (lastname == null || lastname.isBlank()) {
            missing.add("lastname");
        }
        return missing;
    }
}
