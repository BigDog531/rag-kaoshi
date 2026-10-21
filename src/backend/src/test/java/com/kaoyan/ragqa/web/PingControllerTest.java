package com.kaoyan.ragqa.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PingControllerTest {

    @Test
    void pingReturnsPong() {
        assertEquals("pong", new PingController().ping());
    }
}
