package com.custoking.ims.platformservice.infrastructure.telegram;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class TelegramCredentialContextTest {
    @Test void springCreatesOptionalAndProvisionedCredentialBeansWithoutNetwork(){
        var runner=new ApplicationContextRunner().withUserConfiguration(TelegramConfiguration.class,TelegramSecretStore.class,TelegramCredentials.class,TelegramBotClient.class);
        runner.run(context->{assertThat(context).hasNotFailed();assertThat(context.getBean(TelegramCredentials.class).setupAvailable()).isFalse();});
        runner.withPropertyValues("telegram.managed-secret=projects/1087017280590/secrets/telegram-bot-dev").run(context->{assertThat(context).hasNotFailed();assertThat(context.getBean(TelegramCredentials.class).setupAvailable()).isTrue();});
        runner.withPropertyValues("telegram.managed-secret=projects/project-name/secrets/telegram-bot-dev").run(context->assertThat(context).hasFailed());
    }
}
