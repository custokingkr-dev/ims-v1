package com.custoking.ims.platformservice.infrastructure.telegram;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.*;

/** Official Bot API, fixed production origin, one POST per submission and sanitized outcomes. */
@Component
public class TelegramBotClient {
    public record Bot(long id,String username) { }
    public record Outcome(String kind,String messageId,String reason,int retryAfterSeconds) { }
    public static final class Failure extends RuntimeException {public Failure(String code) {super(code);}}
    private final TelegramConfiguration configuration;
    private final URI origin;
    private final Duration deadline;
    private final TelegramHttp http;
    @Autowired public TelegramBotClient(TelegramConfiguration configuration) {this(configuration,URI.create("https://api.telegram.org"),Duration.ofSeconds(8));}
    /** Package-only fixture origin. Production has no configurable origin or redirect path. */
    TelegramBotClient(TelegramConfiguration configuration,URI origin,Duration deadline) {this(configuration,origin,deadline,new TelegramHttp());}
    private TelegramBotClient(TelegramConfiguration configuration,URI origin,Duration deadline,TelegramHttp http){this.configuration=configuration;this.origin=origin;this.deadline=deadline;this.http=http;}
    public TelegramBotClient using(TelegramConfiguration credential){return new TelegramBotClient(credential,origin,deadline,http);}
    private TelegramHttp.Reply call(String method,Map<String,?> payload) {
        if(!configuration.configured()) throw new Failure("BOT_NOT_CONFIGURED");
        var request=HttpRequest.newBuilder(origin.resolve("/bot"+configuration.token()+"/"+method)).timeout(deadline)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(TelegramHttp.JSON.writeValueAsBytes(payload))).build();
        return http.exchange(request,deadline);
    }
    private JsonNode result(String method,Map<String,?> payload) {
        var reply=call(method,payload);var body=reply.body();
        if(reply.status()!=200 || !valid(body) || !body.path("ok").asBoolean() || !body.has("result")) throw new Failure("BOT_API_UNAVAILABLE");
        return body.get("result");
    }
    private static boolean valid(JsonNode body) {return body!=null&&body.isObject()&&body.path("ok").isBoolean()&&!(body.path("ok").asBoolean()&&body.has("error_code"));}
    public Bot identity() {
        var bot=result("getMe",Map.of());String username=bot.path("username").asText("");long id=bot.path("id").asLong(0);
        if(!bot.isObject()||!bot.path("id").isIntegralNumber()||id<=0||!bot.path("is_bot").isBoolean()||!bot.path("is_bot").asBoolean()||!username.matches("[A-Za-z0-9_]{5,32}")) throw new Failure("INVALID_BOT_IDENTITY");
        return new Bot(id,username);
    }
    public boolean hasNoWebhook() {
        var info=result("getWebhookInfo",Map.of());return info.isObject()&&info.path("url").isString()&&info.path("url").asText().isBlank();
    }
    public List<JsonNode> updates(long offset) {
        if(offset<0) throw new Failure("INVALID_OFFSET");
        var rows=result("getUpdates",Map.of("offset",offset,"limit",10,"timeout",1,"allowed_updates",List.of("message","my_chat_member")));
        if(!rows.isArray()||rows.size()>10) throw new Failure("INVALID_UPDATES");
        List<JsonNode> values=new ArrayList<>();for(var row:rows) {
            if(!row.isObject()||!row.path("update_id").isIntegralNumber()||row.path("update_id").asLong(-1)<0) throw new Failure("INVALID_UPDATES");values.add(row);
        }return List.copyOf(values);
    }
    public boolean isGroupAdmin(String chatId,long userId) {
        if(!chatId.matches("-[1-9][0-9]{0,18}")||userId<=0) return false;
        // getChatMember is only guaranteed for other users when the bot is itself an admin.
        // The administrator list avoids requiring those extra group privileges.
        var members=result("getChatAdministrators",Map.of("chat_id",chatId));
        if(!members.isArray()||members.size()>200)throw new Failure("INVALID_GROUP_ADMINISTRATORS");
        for(var member:members)if(member.path("user").path("id").isIntegralNumber()&&member.path("user").path("id").asLong(0)==userId
                &&member.path("user").path("is_bot").isBoolean()&&!member.path("user").path("is_bot").asBoolean()
                &&Set.of("administrator","creator").contains(member.path("status").asText("")))return true;
        return false;
    }
    public Outcome send(String chatId,String text,long botId) {
        if(!configuration.configured()||!configuration.liveAdmission()) return rejected("DELIVERY_DISABLED");
        if(chatId==null||!chatId.matches("-?[1-9][0-9]{0,18}")||text==null||text.isBlank()||text.codePointCount(0,text.length())>4096||botId<=0) return rejected("INVALID_MESSAGE");
        try {Long.parseLong(chatId);}catch(NumberFormatException invalid) {return rejected("INVALID_MESSAGE");}
        try {
            var reply=call("sendMessage",Map.of("chat_id",chatId,"text",text,"link_preview_options",Map.of("is_disabled",true)));
            var body=reply.body();if(!valid(body)||reply.status()>=500||reply.status()<200||reply.status()>=300&&reply.status()<400) return unknown();
            if(reply.status()==200&&body.path("ok").asBoolean()) {
                var message=body.path("result");long id=message.path("message_id").asLong(0);
                if(!message.isObject()||!message.path("message_id").isIntegralNumber()||id<=0||!message.path("chat").path("id").isIntegralNumber()
                        ||!chatId.equals(message.path("chat").path("id").asText())||!message.path("from").path("id").isIntegralNumber()
                        ||message.path("from").path("id").asLong(0)!=botId||!message.path("from").path("is_bot").isBoolean()||!message.path("from").path("is_bot").asBoolean()) return unknown();
                return new Outcome("ACCEPTED",Long.toString(id),"TELEGRAM_ACCEPTED",0);
            }
            if(body.path("ok").asBoolean()||!body.path("error_code").isIntegralNumber()||body.path("error_code").asInt()!=reply.status()) return unknown();
            return switch(reply.status()) {
                case 429 -> new Outcome("RATE_LIMIT",null,"RATE_LIMIT",Math.max(1,Math.min(86400,body.path("parameters").path("retry_after").asInt(60))));
                case 401 -> rejected("BOT_UNAUTHORIZED");
                case 403 -> rejected("DESTINATION_REJECTED");
                case 400 -> rejected(body.path("parameters").has("migrate_to_chat_id")?"CHAT_MIGRATED":"MESSAGE_REJECTED");
                default -> unknown();
            };
        }catch(Failure unavailable) {return "TRANSPORT_CAPACITY".equals(unavailable.getMessage())?rejected("TRANSPORT_CAPACITY"):unknown();}
    }
    private static Outcome rejected(String reason) {return new Outcome("REJECTED",null,reason,0);}
    private static Outcome unknown() {return new Outcome("UNKNOWN",null,"SUBMISSION_UNCONFIRMED",0);}
}
