package com.ndrrescue.console;

import com.ndrrescue.brand.Brands;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;

/** Read only: what each brand lets the agent do. It is changed in the configuration, not from a page. */
@Controller
class BrandsController {

    record Row(String name, String tone, String actions, String languages) {
    }

    private final Brands brands;

    BrandsController(Brands brands) {
        this.brands = brands;
    }

    @GetMapping("/console/brands")
    String brands(@RequestAttribute boolean demo, Model model) {
        List<Brands.Brand> all = new ArrayList<>(brands.listed());
        all.add(new Brands.Brand("Any other brand", null, null, null));
        model.addAttribute("rows", all.stream()
                .map(brand -> new Row(brand.name(), brand.formal() ? "Formal" : "Friendly",
                        String.join(", ", brand.actions().stream().map(BrandsController::action).toList()),
                        String.join(", ", brand.languages().stream().map(Labels::language).toList())))
                .toList());
        model.addAttribute("demo", demo);
        return "brands";
    }

    private static String action(String code) {
        return switch (code) {
            case "reschedule" -> "Change the delivery day";
            case "address" -> "Change the address";
            case "prepaid" -> "Switch to online payment";
            case "return" -> "Send the parcel back";
            default -> code;
        };
    }
}
