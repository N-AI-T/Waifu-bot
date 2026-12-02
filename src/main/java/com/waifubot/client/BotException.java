package com.waifubot.client;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;

import java.util.concurrent.CompletionException;

class BotException extends RuntimeException {
    private final String messageKey;
    private final Object[] arguments;

    BotException(String messageKey, Object... arguments) {
        super(messageKey);
        this.messageKey = messageKey;
        this.arguments = arguments;
    }

    static Component describe(Throwable error) {
        while (error instanceof CompletionException && error.getCause() != null) {
            error = error.getCause();
        }
        if (error instanceof BotException problem) {
            return new TranslatableComponent("waifubot." + problem.messageKey, problem.arguments);
        }
        return new TranslatableComponent("waifubot.error.network");
    }
}
