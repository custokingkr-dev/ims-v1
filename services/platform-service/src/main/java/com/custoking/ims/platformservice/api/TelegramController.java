package com.custoking.ims.platformservice.api;

import com.custoking.ims.platformservice.application.telegram.TelegramService;
import com.custoking.ims.platformservice.application.telegram.TelegramService.*;
import com.custoking.ims.platformservice.application.telegram.Telegram.LinkSpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@RestController
@RequestMapping("/api/v1/notifications/telegram")
public class TelegramController {
    private final TelegramService service;
    private final String serviceToken;
    public TelegramController(TelegramService service,@Value("${notification.status.token:}") String token){this.service=service;this.serviceToken=token==null?"":token.trim();}
    @GetMapping("/settings")
    public SettingsView settings(@RequestHeader(value="X-Notification-Service-Token",required=false) String token){authorize(token);return service.settings();}
    @PutMapping("/settings")
    public SettingsView changeMode(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) ModeChange change){authorize(token);return service.changeMode(change);}
    @PostMapping("/verify")
    public SettingsView verify(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) Version version){authorize(token);if(version==null||version.expectedVersion()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Current version required");return service.verify(version.expectedVersion());}
    @PutMapping("/bot")
    public SettingsView connectBot(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) BotChange change){authorize(token);return service.connectBot(change);}
    @PostMapping("/bot/disconnect")
    public SettingsView disconnectBot(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) Version change){authorize(token);return service.disconnectBot(change);}
    @PostMapping("/sync")
    public Map<String,Integer> sync(@RequestHeader(value="X-Notification-Service-Token",required=false) String token){authorize(token);return Map.of("processed",service.sync());}
    @GetMapping("/destinations")
    public List<DestinationView> destinations(@RequestHeader(value="X-Notification-Service-Token",required=false) String token){authorize(token);return service.destinations();}
    @PutMapping("/destinations/{id}")
    public DestinationView destination(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@PathVariable UUID id,@RequestBody(required=false) DestinationChange change){authorize(token);return service.updateDestination(id,change);}
    @PostMapping("/invitations")
    public Invitation invite(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) LinkSpec spec){authorize(token);return service.invite(spec);}
    @GetMapping("/messages")
    public List<MessageView> history(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestParam(defaultValue="0") long before){authorize(token);return service.history(before);}
    @GetMapping("/messages/{id}")
    public MessageView message(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@PathVariable UUID id){authorize(token);return service.message(id);}
    @PostMapping("/messages")
    public MessageView create(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@RequestBody(required=false) MessageChange change){authorize(token);return service.create(change);}
    @PutMapping("/messages/{id}")
    public MessageView edit(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@PathVariable UUID id,@RequestBody(required=false) MessageChange change){authorize(token);return service.edit(id,change);}
    @PostMapping("/messages/{id}/cancel")
    public MessageView cancel(@RequestHeader(value="X-Notification-Service-Token",required=false) String token,@PathVariable UUID id,@RequestBody(required=false) Version version){authorize(token);return service.cancel(id,version);}
    private void authorize(String token){
        if(serviceToken.isBlank() || token==null || !MessageDigest.isEqual(serviceToken.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid notification service token");
        TelegramService.authorize("telegram:read",false);
    }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String,String>> unreadableBody(){return ResponseEntity.badRequest().body(Map.of("message","Invalid Telegram request body"));}
}
