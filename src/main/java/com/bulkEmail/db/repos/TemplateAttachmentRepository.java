package com.bulkEmail.db.repos;

import com.bulkEmail.db.models.TemplateAttachment;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TemplateAttachmentRepository extends MongoRepository<TemplateAttachment, String> {
    List<TemplateAttachment> findByTemplateIdAndDeletedFalse(String templateId);

    Optional<TemplateAttachment> findByIdAndTemplateId(String id, String templateId);
}