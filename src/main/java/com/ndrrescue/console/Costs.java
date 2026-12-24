package com.ndrrescue.console;

import com.ndrrescue.llm.UsageLog;
import java.util.Comparator;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What a rescue would cost at list prices, in rupees. The demo runs on free tiers, so this is an
 * estimate for a real rollout: model tokens plus one WhatsApp utility message for each message sent.
 * Hosting and database are left out.
 */
@Component
class Costs implements UsageLog {

    private static final Logger log = LoggerFactory.getLogger(Costs.class);

    record Price(double input, double output) {
    }

    record Estimate(double modelRupees, int messagesSent, double messageRupees, int rescued) {

        /** Null until something has been rescued. */
        public Double perRescue() {
            return rescued == 0 ? null : (modelRupees + messageRupees) / rescued;
        }
    }

    private record Used(String model, long prompt, long completion) {
    }

    private final JdbcClient db;
    private final Map<String, Price> prices;
    private final double usdInr;
    private final double messageRupees;

    Costs(JdbcClient db, Environment environment, @Value("${app.cost.usd-inr}") double usdInr,
          @Value("${app.cost.whatsapp-inr-per-message}") double messageRupees) {
        this.db = db;
        this.usdInr = usdInr;
        this.messageRupees = messageRupees;
        this.prices = Binder.get(environment)
                .bind("app.cost.usd-per-million", Bindable.mapOf(String.class, Price.class))
                .orElse(Map.of());
    }

    @Override
    public void used(String model, int promptTokens, int completionTokens) {
        try {
            db.sql("INSERT INTO model_usage (model, prompt_tokens, completion_tokens) VALUES (?, ?, ?)")
                    .params(model, promptTokens, completionTokens)
                    .update();
        } catch (RuntimeException e) {
            // Counting must never cost the customer an answer.
            log.warn("Model usage not recorded: {}", e.getClass().getSimpleName());
        }
    }

    Estimate estimate(int rescued) {
        double dollars = db.sql("SELECT model, sum(prompt_tokens) AS prompt, sum(completion_tokens) AS completion "
                        + "FROM model_usage GROUP BY model")
                .query(Used.class)
                .list()
                .stream()
                .mapToDouble(used -> {
                    // A model with no listed price is counted at the dearest one, never as free.
                    Price price = prices.getOrDefault(key(used.model()), dearest());
                    return (used.prompt() * price.input() + used.completion() * price.output()) / 1_000_000;
                })
                .sum();
        int sent = db.sql("SELECT count(*) FROM messages WHERE direction = 'OUT' AND NOT by_ops")
                .query(Integer.class)
                .single();
        return new Estimate(dollars * usdInr, sent, sent * messageRupees, rescued);
    }

    /** "openai/gpt-oss-120b" is configured as "gpt-oss-120b": a slash cannot be part of a property name. */
    private static String key(String model) {
        return model.substring(model.indexOf('/') + 1).replace('.', '-');
    }

    private Price dearest() {
        return prices.values().stream().max(Comparator.comparingDouble(Price::output)).orElse(new Price(0, 0));
    }
}
