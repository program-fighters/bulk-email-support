package com.bulkEmail.web.controllers;

import com.bulkEmail.service.ComponentService;
import com.bulkEmail.web.dto.TemplateComponent;
import com.bulkEmail.web.dto.ApiResponse;
import com.bulkEmail.service.ComponentService.Kind;
import com.bulkEmail.web.dto.TemplateDtos.ComponentRequest;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Template Header/Footer")
@RestController
@RequestMapping("/api/v1/templates/components/{kind}")
@PreAuthorize("hasRole('SYSTEM_ADMIN')")
@RequiredArgsConstructor
public class ComponentController {
    private final ComponentService service;

    private static Kind kind(String path) {
        return switch (path) {
            case "headers" -> Kind.HEADER;
            case "footers" -> Kind.FOOTER;
            default -> throw new IllegalArgumentException("Unknown component type: " + path);
        };
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TemplateComponent> create(@PathVariable String kind, @Valid @RequestBody ComponentRequest req) {
        return ApiResponse.ok(service.create(kind(kind), req));
    }

    @PutMapping("/{id}")
    public ApiResponse<TemplateComponent> update(@PathVariable String kind, @PathVariable String id, @Valid @RequestBody ComponentRequest req) {
        return ApiResponse.ok(service.update(kind(kind), id, req));
    }

    @GetMapping
    public ApiResponse<List<TemplateComponent>> list(@PathVariable String kind) {
        return ApiResponse.ok(service.list(kind(kind)));
    }

    @GetMapping("/{id}")
    public ApiResponse<TemplateComponent> get(@PathVariable String kind, @PathVariable String id) {
        return ApiResponse.ok(service.get(kind(kind), id));
    }

    @PostMapping("/{id}/activate")
    public ApiResponse<TemplateComponent> activate(@PathVariable String kind, @PathVariable String id) {
        return ApiResponse.ok(service.setActive(kind(kind), id, true));
    }

    @PostMapping("/{id}/deactivate")
    public ApiResponse<TemplateComponent> deactivate(@PathVariable String kind, @PathVariable String id) {
        return ApiResponse.ok(service.setActive(kind(kind), id, false));
    }
}
