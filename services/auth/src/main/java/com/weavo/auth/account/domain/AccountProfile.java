package com.weavo.auth.account.domain;

import java.util.UUID;

public record AccountProfile(UUID userId, String email, String name) {}
