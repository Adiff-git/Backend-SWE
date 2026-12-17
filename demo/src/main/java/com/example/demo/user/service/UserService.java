package com.example.demo.user.service;
import com.example.demo.user.entity.User;
import com.example.demo.user.dto.request.UpdateUserRequest;
import com.example.demo.user.dto.response.PrivateUserResponse;
import com.example.demo.user.dto.response.PublicUserResponse;
import jakarta.validation.Valid;
public interface UserService {
    User getUserEntity(Long id);
    User getUserEntityForUpdate(Long id);
    PrivateUserResponse getCurrentUser(Long actorId);
    PublicUserResponse getUser(Long id);
    PrivateUserResponse updateUser(Long actorId,@Valid UpdateUserRequest request);
    java.util.Optional<Long> resolveSecurityIdentifier(String identifier);
    com.example.demo.user.dto.response.UserSecuritySnapshot getUserSecuritySnapshot(Long id);
    Long createAuthenticationUser(String username,String encodedPassword);
    Long createVerifiedAccount(String email, String encodedPassword, java.time.Instant verifiedAt);
    void replaceVerifiedEmail(Long id, String email, java.time.Instant verifiedAt);
    void setInitialEncodedPassword(Long id, String encodedPassword);
    void replaceEncodedPassword(Long id,String encodedPassword);
    /** Soft delete: sets the account status to INACTIVE. The row and its history stay. */
    void deactivateAccount(Long id, java.time.Instant at);
    /** Sets an INACTIVE account back to ACTIVE. Called when its owner signs in again. */
    void reactivateAccount(Long id);
}
