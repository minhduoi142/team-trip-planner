package com.tripplanner.push;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DeviceLabelsTest {

    @Test
    void recognisesCommonDevices() {
        assertThat(DeviceLabels.fromUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1")).isEqualTo("iPhone · Safari");
        assertThat(DeviceLabels.fromUserAgent("Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")).isEqualTo("Điện thoại Android · Chrome");
        assertThat(DeviceLabels.fromUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120.0 Safari/537.36 Edg/120.0")).isEqualTo("Windows · Edge");
        assertThat(DeviceLabels.fromUserAgent(null)).isEqualTo("Thiết bị không rõ");
    }
}
