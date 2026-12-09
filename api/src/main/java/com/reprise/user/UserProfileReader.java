package com.reprise.user;

import java.util.UUID;

import com.reprise.user.dto.response.UserResponse;

public interface UserProfileReader {

  UserResponse profile(UUID userId);
}
