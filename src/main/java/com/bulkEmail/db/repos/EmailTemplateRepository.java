package com.bulkEmail.db.repos;

import com.bulkEmail.db.models.EmailTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface EmailTemplateRepository extends MongoRepository<EmailTemplate, String> {
    Optional<EmailTemplate> findByTemplateCodeAndDeletedFalse(String code);

    boolean existsByTemplateCode(String code);

    @Query("{ 'deleted': false, $or: [ { 'templateName': { $regex: ?0, $options: 'i' } }, { 'templateCode': { $regex: ?0, $options: 'i' } }, { 'subject': { $regex: ?0, $options: 'i' } } ] }")
    Page<EmailTemplate> search(String regex, Pageable pageable);

    @Query("{ 'deleted': false, 'active': true, $and: [ { $or: [ { 'allowedUserIds': null }, { 'allowedUserIds': { $size: 0 } }, { 'allowedUserIds': ?1 } ] }, { $or: [ { 'templateName': { $regex: ?0, $options: 'i' } }, { 'templateCode': { $regex: ?0, $options: 'i' } } ] } ] }")
    Page<EmailTemplate> searchForMailer(String regex, String userId, Pageable pageable);
}