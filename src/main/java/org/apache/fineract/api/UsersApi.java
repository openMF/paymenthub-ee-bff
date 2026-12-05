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

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.fineract.organisation.role.Role;
import org.apache.fineract.organisation.role.RoleRepository;
import org.apache.fineract.organisation.user.AppUser;
import org.apache.fineract.organisation.user.AppUserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static java.util.stream.Collectors.toList;
import static org.apache.fineract.api.AssignmentAction.ASSIGN;

@RestController
@SecurityRequirement(name = "auth")
@RequestMapping("/api/v1")
@Tag(name = "Users API")
public class UsersApi {

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AppUserRepository appuserRepository;

    @Autowired
    private RoleRepository roleRepository;

    @GetMapping(path = "/users", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<UserResponse> retrieveAll() {
        return this.appuserRepository.findAll().stream().map(UserResponse::of).toList();
    }

    @GetMapping(path = "/user/{userId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<UserResponse> retrieveOne(@PathVariable("userId") Long userId) {
        return ResponseEntity.of(appuserRepository.findById(userId).map(UserResponse::of));
    }

    @GetMapping(path = "/user/{userId}/roles", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Collection<Role>> retrieveRoles(@PathVariable("userId") Long userId) {
        return ResponseEntity.of(appuserRepository.findById(userId).map(AppUser::getRoles));
    }

    @PostMapping(path = "/user", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> create(@RequestBody UserRequest request) {
        List<String> missing = request.missingForCreate();
        if (!missing.isEmpty()) {
            // the m_appuser columns are NOT NULL: these were a 500 from the database before
            return ResponseEntity.badRequest().body("Missing: " + String.join(", ", missing));
        }
        if (appuserRepository.findAppUserByName(request.username()) != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        // TODO enforce password policy
        AppUser user = new AppUser();
        user.setUsername(request.username());
        applyProfile(user, request);
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setLastTimePasswordUpdated(new Date());
        appuserRepository.saveAndFlush(user);
        return ResponseEntity.ok().build();
    }

    @PutMapping(path = "/user/{userId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> update(@PathVariable("userId") Long userId, @RequestBody UserRequest request) {
        Optional<AppUser> found = appuserRepository.findById(userId);
        if (found.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        AppUser user = found.get();
        List<String> blank = request.blankRequiredFields();
        if (!blank.isEmpty()) {
            // the columns are NOT NULL and create rejects blanks; an update set them to ""
            return ResponseEntity.badRequest().body("Blank: " + String.join(", ", blank));
        }
        if (request.username() != null && !request.username().equals(user.getUsername())) {
            AppUser other = appuserRepository.findAppUserByName(request.username());
            if (other != null) {
                return ResponseEntity.status(HttpStatus.CONFLICT).build();
            }
            user.setUsername(request.username());
        }
        applyProfile(user, request);
        if (request.hasPassword()) {
            user.setPassword(passwordEncoder.encode(request.password()));
            user.setLastTimePasswordUpdated(new Date());
        }
        appuserRepository.saveAndFlush(user);
        return ResponseEntity.ok().build();
    }

    /** Copies the profile and account flags the request gives; the rest of the user is left as it is. */
    private static void applyProfile(AppUser user, UserRequest request) {
        if (request.email() != null) {
            user.setEmail(request.email());
        }
        if (request.firstname() != null) {
            user.setFirstname(request.firstname());
        }
        if (request.lastname() != null) {
            user.setLastname(request.lastname());
        }
        if (request.enabled() != null) {
            user.setEnabled(request.enabled());
        }
        if (request.accountNonExpired() != null) {
            user.setAccountNonExpired(request.accountNonExpired());
        }
        if (request.accountNonLocked() != null) {
            user.setAccountNonLocked(request.accountNonLocked());
        }
        if (request.credentialsNonExpired() != null) {
            user.setCredentialsNonExpired(request.credentialsNonExpired());
        }
        if (request.firstTimeLoginRemaining() != null) {
            user.setFirstTimeLoginRemaining(request.firstTimeLoginRemaining());
        }
        if (request.passwordNeverExpires() != null) {
            user.setPasswordNeverExpires(request.passwordNeverExpires());
        }
    }

    @DeleteMapping(path = "/user/{userId}", produces = MediaType.TEXT_HTML_VALUE)
    public void delete(@PathVariable("userId") Long userId, HttpServletResponse response) {
        if(appuserRepository.findById(userId).isPresent()) {
            appuserRepository.deleteById(userId);
        } else {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    @PutMapping(path = "/user/{userId}/roles", consumes = MediaType.APPLICATION_JSON_VALUE)
    public void userAssignment(@PathVariable("userId") Long userId, @RequestParam("action") AssignmentAction action,
                               @RequestBody EntityAssignments assignments, HttpServletResponse response) {
        AppUser existingUser = appuserRepository.findById(userId).orElse(null);
        if (existingUser != null) {
            Collection<Role> rolesToAssign = existingUser.getRoles();
            List<Long> existingRoleIds = rolesToAssign.stream()
                    .map(Role::getId)
                    .collect(toList());
            List<Role> deltaRoles = assignments.getEntityIds().stream()
                    .filter(id -> {
                        if (ASSIGN.equals(action)) {
                            return !existingRoleIds.contains(id);
                        } else { // revoke
                            return existingRoleIds.contains(id);
                        }
                    })
                    .map(id -> {
                        Role r = roleRepository.findById(id).orElse(null);
                        if (r == null) {
                            throw new RuntimeException("Invalid role id: " + id + " can not continue assignment!");
                        } else {
                            return r;
                        }
                    }).collect(toList());

            if (!deltaRoles.isEmpty()) {
                if (ASSIGN.equals(action)) {
                    rolesToAssign.addAll(deltaRoles);
                } else { // revoke
                    rolesToAssign.removeAll(deltaRoles);
                }
                existingUser.setRoles(rolesToAssign);
                appuserRepository.saveAndFlush(existingUser);
            }
        } else {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }
}