package com.bulkEmail.service;

import com.bulkEmail.common.exceptions.ApiException;
import com.bulkEmail.common.utils.HtmlSanitizer;
import com.bulkEmail.web.dto.TemplateComponent;
import com.bulkEmail.web.dto.TemplateDtos.ComponentRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class ComponentService {
    private final MongoTemplate mongo;
    private final AuditService audit;

    public enum Kind {
        HEADER(TemplateComponent.HEADERS), FOOTER(TemplateComponent.FOOTERS);
        final String collection;

        Kind(String c) {
            this.collection = c;
        }
    }

    public TemplateComponent create(Kind kind, ComponentRequest req) {
        log.debug("Creating {} name={}", kind, req.name());
        HtmlSanitizer.assertSafe("html", req.html());
        TemplateComponent c = TemplateComponent.builder().name(req.name().trim()).html(req.html())
                .active(req.active() == null || req.active()).version(1).build();
        c = mongo.insert(c, kind.collection);
        log.debug("{} created id={}", kind, c.getId());
        audit.log(kind + "_CREATED", kind.name(), c.getId(), Map.of("name", c.getName()));
        return c;
    }

    public TemplateComponent update(Kind kind, String id, ComponentRequest req) {
        log.debug("Updating {} id={} name={}", kind, id, req.name());
        HtmlSanitizer.assertSafe("html", req.html());
        TemplateComponent c = get(kind, id);
        c.setName(req.name().trim());
        c.setHtml(req.html());
        if (req.active() != null) c.setActive(req.active());
        c.setVersion(c.getVersion() + 1);
        c = mongo.save(c, kind.collection);
        log.debug("{} id={} updated to version={}", kind, id, c.getVersion());
        audit.log(kind + "_UPDATED", kind.name(), id, Map.of("version", c.getVersion()));
        return c;
    }

    public TemplateComponent setActive(Kind kind, String id, boolean active) {
        log.debug("Setting {} id={} active={}", kind, id, active);
        TemplateComponent c = get(kind, id);
        c.setActive(active);
        c = mongo.save(c, kind.collection);
        audit.log(kind + (active ? "_ACTIVATED" : "_DEACTIVATED"), kind.name(), id, Map.of());
        return c;
    }

    public TemplateComponent get(Kind kind, String id) {
        TemplateComponent c = mongo.findById(id, TemplateComponent.class, kind.collection);
        if (c == null) {
            log.debug("{} id={} not found", kind, id);
            throw ApiException.notFound(kind.name(), id);
        }
        return c;
    }

    public List<TemplateComponent> list(Kind kind) {
        List<TemplateComponent> list = mongo.find(new Query().with(Sort.by("name")), TemplateComponent.class, kind.collection);
        log.debug("Listed {} {} components", list.size(), kind);
        return list;
    }

    public TemplateComponent requireActive(Kind kind, String id) {
        TemplateComponent c = get(kind, id);
        if (!c.isActive()) {
            log.debug("{} id={} is inactive", kind, id);
            throw ApiException.badRequest(kind + " " + id + " is inactive");
        }
        return c;
    }
}
