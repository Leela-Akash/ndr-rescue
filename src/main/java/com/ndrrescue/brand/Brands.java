package com.ndrrescue.brand;

import java.util.List;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * What each brand wants: its tone, what the agent may change for it, and the languages it writes in.
 * A brand that is not listed gets a friendly tone, every action and every language. STOP is not an
 * "action": it always works.
 */
@Component
public class Brands {

    public record Brand(String name, String tone, List<String> actions, List<String> languages) {

        public Brand {
            tone = tone == null ? "friendly" : tone;
            actions = actions == null ? List.of("reschedule", "address", "prepaid", "return") : List.copyOf(actions);
            languages = languages == null || languages.isEmpty() ? List.of("en", "hinglish", "hi", "ta")
                    : List.copyOf(languages);
        }

        public boolean formal() {
            return tone.equals("formal");
        }

        public boolean allows(String action) {
            return actions.contains(action);
        }
    }

    private final List<Brand> brands;

    Brands(Environment environment) {
        this.brands = Binder.get(environment).bind("app.brands", Bindable.listOf(Brand.class)).orElse(List.of());
    }

    /** The brands with their own settings, for the console's read-only view. */
    public List<Brand> listed() {
        return brands;
    }

    public Brand of(String name) {
        return brands.stream()
                .filter(brand -> brand.name().equalsIgnoreCase(name))
                .findFirst()
                .orElseGet(() -> new Brand(name, null, null, null));
    }
}
