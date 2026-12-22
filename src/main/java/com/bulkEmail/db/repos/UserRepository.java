package com.bulkEmail.db.repos;

import com.bulkEmail.common.enums.Role;
import com.bulkEmail.db.models.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserRepository extends MongoRepository<User, String> {
    Optional<User> findByEmailIgnoreCaseAndDeletedFalse(String email);

    boolean existsByEmailIgnoreCase(String email);

    long countByRoleAndActiveTrueAndDeletedFalse(Role role);

    @Query("{ 'deleted': false, $or: [ { 'email': { $regex: ?0, $options: 'i' } }, { 'fullName': { $regex: ?0, $options: 'i' } } ] }")
    Page<User> search(String regex, Pageable pageable);

    @Query("{ 'deleted': false, 'role': ?1, $or: [ { 'email': { $regex: ?0, $options: 'i' } }, { 'fullName': { $regex: ?0, $options: 'i' } } ] }")
    Page<User> searchByRole(String regex, Role role, Pageable pageable);
}
