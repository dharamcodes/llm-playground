package com.techendear.app.common.constant;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum IndexOption {
    ASC(1),
    DESC(-1);

    private final int bsonDirection;
}
