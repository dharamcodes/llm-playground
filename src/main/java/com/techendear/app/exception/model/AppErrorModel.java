package com.techendear.app.exception.model;

import java.time.Instant;

public record AppErrorModel(String errorCode, String message, Instant timestamp) {}
