package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.application.whatsapp.OperationalWhatsappAdministration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
@RequestMapping("/api/v1/notifications/order-date-alerts/settings")
public class OperationalWhatsappSettingsController {
    private final OperationalWhatsappAdministration administration;
    private final String token;
    public OperationalWhatsappSettingsController(OperationalWhatsappAdministration administration,@Value("${notification.status.token:}") String token) {
        this.administration=administration;this.token=token==null?"":token.trim();
    }
    @GetMapping
    public OperationalWhatsappAdministration.SettingsView settings(@RequestHeader(value="X-Notification-Service-Token",required=false) String supplied) {
        requireToken(supplied);return administration.settings();
    }
    @PutMapping
    public OperationalWhatsappAdministration.SettingsView update(@RequestHeader(value="X-Notification-Service-Token",required=false) String supplied,
            @RequestBody(required=false) OperationalWhatsappAdministration.SettingsChange change) {
        requireToken(supplied);return administration.update(change);
    }
    private void requireToken(String supplied) {
        if(token.isBlank() || supplied==null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid notification service token");
    }
}
