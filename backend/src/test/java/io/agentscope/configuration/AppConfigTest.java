package io.agentscope.configuration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AppConfigTest {

    AppConfig appConfig = new AppConfig();

    @BeforeEach
    void setUp() {
    }

    @Test
    void getAliyunAccessKeyId() {
        String ak = appConfig.getAliyunAccessKeyId();
        assertNotNull(ak);
    }

    @Test
    void getAliyunAccessKeySecret() {
    }

    @Test
    void getAliyunAccountId() {
    }
}
