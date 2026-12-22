package com.bulkEmail.web.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;

import java.time.Instant;

/** Common header/footer HTML block. Stored in email_template_headers or email_template_footers. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TemplateComponent {
    public static final String HEADERS = "email_template_headers";
    public static final String FOOTERS = "email_template_footers";

    @Id
    private String id;
    private String name;
    private String html;
    private boolean active;
    private int version;
    @CreatedBy
    private String createdBy;
    @LastModifiedBy
    private String updatedBy;
    @CreatedDate
    private Instant createdAt;
    @LastModifiedDate
    private Instant updatedAt;
}
