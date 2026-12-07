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
import org.apache.fineract.organisation.permission.Permission;
import org.apache.fineract.organisation.permission.PermissionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletResponse;
import java.util.List;


@RestController
@SecurityRequirement(name = "auth")
@RequestMapping("/api/v1")
public class PermissionsApi {

    @Autowired
    private PermissionRepository permissionRepository;

    @GetMapping(path = "/permissions", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Permission> retrieveAll() {
        return this.permissionRepository.findAll();
    }

    @GetMapping(path = "/permission/{permissionId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Permission retrieveOne(@PathVariable("permissionId") Long permissionId, HttpServletResponse response) {
        Permission permission = permissionRepository.findById(permissionId).orElse(null);
        if(permission != null) {
            return permission;
        } else {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return null;
        }
    }

    @PostMapping(path = "/permission", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> create(@RequestBody PermissionRequest request) {
        if (request.code() == null || request.code().isBlank()) {
            // m_permission.code is NOT NULL: a missing code was a 500
            return ResponseEntity.badRequest().body("Missing: code");
        }
        if (permissionRepository.findOneByCode(request.code()) != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        Permission permission = new Permission();
        permission.setCode(request.code());
        permission.setGrouping(request.grouping());
        permission.setEntityName(request.entityName());
        permission.setActionName(request.actionName());
        permission.setCanMakerChecker(Boolean.TRUE.equals(request.canMakerChecker()));
        permissionRepository.saveAndFlush(permission);
        return ResponseEntity.ok().build();
    }

    @PutMapping(path = "/permission/{permissionId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public void update(@PathVariable("permissionId") Long permissionId, @RequestBody PermissionRequest request,
            HttpServletResponse response) {
        Permission existing = permissionRepository.findById(permissionId).orElse(null);
        if (existing != null) {
            if (request.grouping() != null) {
                existing.setGrouping(request.grouping());
            }
            if (request.code() != null && !request.code().equals(existing.getCode())) {
                if (request.code().isBlank() || permissionRepository.findOneByCode(request.code()) != null) {
                    // blank, or another permission's code (a 500 from the unique key before)
                    response.setStatus(request.code().isBlank() ? HttpServletResponse.SC_BAD_REQUEST : HttpServletResponse.SC_CONFLICT);
                    return;
                }
                existing.setCode(request.code());
            }
            if (request.entityName() != null) {
                existing.setEntityName(request.entityName());
            }
            if (request.actionName() != null) {
                existing.setActionName(request.actionName());
            }
            if (request.canMakerChecker() != null) {
                existing.setCanMakerChecker(request.canMakerChecker());
            }
            permissionRepository.saveAndFlush(existing);
        } else {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    @DeleteMapping(path = "/permission/{permissionId}")
    public void delete(@PathVariable("permissionId") Long permissionId, HttpServletResponse response) {
        if(permissionRepository.existsById(permissionId)) {
            permissionRepository.deleteById(permissionId);
        } else {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }
}
