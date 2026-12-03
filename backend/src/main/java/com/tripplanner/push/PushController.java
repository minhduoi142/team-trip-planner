package com.tripplanner.push;

import com.tripplanner.auth.CurrentUser;
import com.tripplanner.push.dto.PushDtos.PushConfigResponse;
import com.tripplanner.push.dto.PushDtos.PushDeviceResponse;
import com.tripplanner.push.dto.PushDtos.PushSubscriptionRequest;
import com.tripplanner.push.dto.PushDtos.PushTestResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Push", description = "Thông báo đẩy lên điện thoại / máy tính (Web Push)")
@RestController
@RequestMapping("/api/v1/push")
@RequiredArgsConstructor
public class PushController {

    private final PushSubscriptionService service;

    @Operation(summary = "Cấu hình Web Push: có bật không và khoá VAPID công khai (applicationServerKey)")
    @GetMapping("/config")
    public PushConfigResponse config() {
        return service.config();
    }

    @Operation(summary = "Đăng ký (hoặc cập nhật) thiết bị này nhận thông báo đẩy",
            description = "Body đúng hình dạng PushSubscription.toJSON() của trình duyệt. Upsert theo endpoint.")
    @PutMapping("/subscriptions")
    public PushDeviceResponse subscribe(@AuthenticationPrincipal Jwt jwt,
                                        @Valid @RequestBody PushSubscriptionRequest request,
                                        @RequestHeader(value = HttpHeaders.USER_AGENT, required = false)
                                        String userAgent) {
        return service.subscribe(CurrentUser.id(jwt), request, userAgent);
    }

    @Operation(summary = "Các thiết bị của tôi đang nhận thông báo đẩy")
    @GetMapping("/subscriptions")
    public List<PushDeviceResponse> devices(@AuthenticationPrincipal Jwt jwt) {
        return service.devices(CurrentUser.id(jwt));
    }

    @Operation(summary = "Tắt thông báo đẩy cho 1 thiết bị của tôi")
    @DeleteMapping("/subscriptions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        service.delete(CurrentUser.id(jwt), id);
    }

    @Operation(summary = "Gửi ngay 1 thông báo thử tới mọi thiết bị của tôi (3 lần/phút)")
    @PostMapping("/test")
    public PushTestResponse test(@AuthenticationPrincipal Jwt jwt) {
        return service.sendTest(CurrentUser.id(jwt));
    }
}
