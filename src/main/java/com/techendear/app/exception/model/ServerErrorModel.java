package com.techendear.app.exception.model;

import java.time.Instant;

public record ServerErrorModel(String errorCode, String message, Instant timestamp, String uri) {}
