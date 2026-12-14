package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.application.telegram.TelegramAutomations;
import com.custoking.ims.platformservice.application.telegram.TelegramService;
import com.custoking.ims.platformservice.application.telegram.TelegramAutomation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@RestController
@RequestMapping("/api/v1/notifications/telegram/automations")
public class TelegramAutomationController {
    private final TelegramAutomations service;private final String serviceToken;
    public TelegramAutomationController(TelegramAutomations service,@Value("${notification.status.token:}") String token){this.service=service;this.serviceToken=token==null?"":token.trim();}
    private void authorize(String token){if(serviceToken.isBlank()||token==null||!MessageDigest.isEqual(serviceToken.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid notification service token");TelegramService.authorize("telegram:manage",true);}
    @GetMapping
    public List<Rule> list(@RequestHeader(value="X-Notification-Service-Token",required=false) String token){authorize(token);return service.list();}
    @PostMapping
    public Rule create(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) Change change){authorize(token);return service.save(null,change);}
    @PutMapping("/{id}")
    public Rule edit(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@PathVariable UUID id,@RequestBody(required=false) Change change){authorize(token);return service.save(id,change);}
    @PostMapping("/preview")
    public Preview preview(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) PreviewRequest request){authorize(token);return service.preview(request);}
    @GetMapping("/{id}/history")
    public History history(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@PathVariable UUID id){authorize(token);return service.history(id);}
}
