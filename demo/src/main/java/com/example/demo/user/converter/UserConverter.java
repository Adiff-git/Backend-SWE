package com.example.demo.user.converter;
import com.example.demo.user.entity.User;
import com.example.demo.user.dto.response.PrivateUserResponse;
import com.example.demo.user.dto.response.PublicUserResponse;
import org.springframework.stereotype.Component;
@Component
public class UserConverter {
    public PrivateUserResponse toPrivate(User user,com.example.demo.media.dto.response.ImageAccessResponse image) {
        return toPrivate(user,image,java.util.List.of());
    }
    public PrivateUserResponse toPrivate(User user,com.example.demo.media.dto.response.ImageAccessResponse image,java.util.List<String> roles) {
        PrivateUserResponse response=toPrivate(user);
        if(image!=null) { response.setProfileImageId(image.getId()); response.setProfileImageUrl(image.getFinalUrl()); }
        response.setRoles(roles==null ? java.util.List.of() : java.util.List.copyOf(roles));
        return response;
    }
    public PublicUserResponse toPublic(User user,com.example.demo.media.dto.response.ImageAccessResponse image) {
        PublicUserResponse response=toPublic(user);
        if(image!=null) { response.setProfileImageId(image.getId()); response.setProfileImageUrl(image.getFinalUrl()); }
        return response;
    }
    public PrivateUserResponse toPrivate(User u) {
        PrivateUserResponse d=new PrivateUserResponse();
        d.setId(u.getId());
        d.setUsername(u.getUsername());
        d.setDisplayName(u.getDisplayName());
        d.setEmail(u.getEmail());
        d.setEmailVerified(u.getEmailVerifiedAt()!=null);d.setHasLocalPassword(u.getPassword()!=null);
        d.setPhoneNumber(u.getPhoneNumber());
        d.setGender(u.getGender());
        d.setDateOfBirth(u.getDateOfBirth());
        d.setAccountStatus(u.getAccountStatus());
        d.setJoinedAt(u.getJoinedAt());
        return d;
    }
    public PublicUserResponse toPublic(User u) {
        PublicUserResponse d=new PublicUserResponse();
        d.setId(u.getId());
        d.setUsername(u.getUsername());
        d.setDisplayName(u.getDisplayName());
        d.setJoinedAt(u.getJoinedAt());
        return d;
    }
}
