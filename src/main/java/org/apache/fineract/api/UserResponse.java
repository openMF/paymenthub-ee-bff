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
import org.apache.fineract.organisation.user.AppUser;

/**
 * A user as the API returns it. It has no credential fields: returning the {@link AppUser} entity itself published every
 * user's bcrypt password hash to any logged-in caller (PHEE-513).
 */
public record UserResponse(Long id, String username, String email, String firstname, String lastname, boolean enabled,
        boolean accountNonExpired, boolean accountNonLocked, boolean credentialsNonExpired, boolean firstTimeLoginRemaining,
        boolean passwordNeverExpires, boolean deleted, Date lastTimePasswordUpdated) {

    static UserResponse of(AppUser user) {
        return new UserResponse(user.getId(), user.getUsername(), user.getEmail(), user.getFirstname(), user.getLastname(),
                user.isEnabled(), user.isAccountNonExpired(), user.isAccountNonLocked(), user.isCredentialsNonExpired(),
                user.isFirstTimeLoginRemaining(), user.isPasswordNeverExpires(), user.isDeleted(), user.getLastTimePasswordUpdated());
    }
}
