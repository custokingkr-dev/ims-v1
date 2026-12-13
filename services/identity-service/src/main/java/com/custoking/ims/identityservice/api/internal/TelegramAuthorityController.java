package com.custoking.ims.identityservice.api.internal;

import com.custoking.ims.identityservice.persistence.TelegramAuthorityRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Set;

/** Cloud Run IAM and MachineCallerFilter admit only Platform for this exact capability; no generic service token. */
@RestController
@RequestMapping("/api/v1/internal/operator-directory")
public class TelegramAuthorityController {
    public record Query(Long userId,String role,String permission) { }
    public record Authority(long userId,String role,String permission,boolean allowed) { }
    private final TelegramAuthorityRepository repository;
    public TelegramAuthorityController(TelegramAuthorityRepository repository) {this.repository=repository;}
    @PostMapping("/telegram-authority")
    public Authority authority(@RequestBody(required=false) Query query) {
        if(query==null||query.userId()==null||query.userId()<=0||!Set.of("OPERATIONS","OPERATOR_SUPERADMIN").contains(query.role()==null?"":query.role())
                ||!Set.of("telegram:read","telegram:send","telegram:manage").contains(query.permission()==null?"":query.permission()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"A current operational actor and Telegram capability are required");
        return new Authority(query.userId(),query.role(),query.permission(),repository.allowed(query.userId(),query.role(),query.permission()));
    }
}
