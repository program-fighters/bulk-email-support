package com.bulkEmail.db.repos;

import com.bulkEmail.db.models.EmailTemplateVersion;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface EmailTemplateVersionRepository extends MongoRepository<EmailTemplateVersion, String> {
    List<EmailTemplateVersion> findByTemplateIdOrderByVersionDesc(String templateId);
}