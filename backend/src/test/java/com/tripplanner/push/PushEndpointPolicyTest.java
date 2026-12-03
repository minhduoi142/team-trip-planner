package com.tripplanner.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class PushEndpointPolicyTest {

    private final PushEndpointPolicy policy = new PushEndpointPolicy(List.of("fcm.googleapis.com",
            "updates.push.services.mozilla.com", "web.push.apple.com", "*.push.apple.com", "*.notify.windows.com"));

    @Test
    void acceptsKnownPushServices() {
        assertThat(policy.check("https://fcm.googleapis.com/fcm/send/abc:def")).isPresent();
        assertThat(policy.check("https://web.push.apple.com/QGuQyavXutnMH")).isPresent();
        assertThat(policy.check("https://api.push.apple.com/3/device/x")).isPresent();
        assertThat(policy.check("https://wns2-par02p.notify.windows.com/w/?token=x")).isPresent();
        assertThat(policy.check("https://FCM.googleapis.com:443/fcm/send/x")).isPresent();
    }

    @Test
    void rejectsEverythingElse() {
        assertThat(policy.check("http://fcm.googleapis.com/fcm/send/x")).isEmpty();
        assertThat(policy.check("https://fcm.googleapis.com.evil.com/x")).isEmpty();
        assertThat(policy.check("https://evil.com/fcm.googleapis.com")).isEmpty();
        assertThat(policy.check("https://user@fcm.googleapis.com/x")).isEmpty();
        assertThat(policy.check("https://fcm.googleapis.com:8443/x")).isEmpty();
        assertThat(policy.check("https://a.b.push.apple.com/x")).isEmpty();   // *. chỉ 1 nhãn
        assertThat(policy.check("https://push.apple.com/x")).isEmpty();
        assertThat(policy.check("https://127.0.0.1/x")).isEmpty();
        assertThat(policy.check("https://[::1]/x")).isEmpty();
        assertThat(policy.check("https://fcm.googleapis.com/" + "a".repeat(1100))).isEmpty();
        assertThat(policy.check(null)).isEmpty();
        assertThat(policy.check("not a url")).isEmpty();
    }
}
