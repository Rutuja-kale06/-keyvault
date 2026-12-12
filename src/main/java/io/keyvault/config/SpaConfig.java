package io.keyvault.config;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the single-page dashboard for client-side routes.
 */
@Controller
public class SpaConfig {

    @GetMapping({"/app", "/app/**"})
    public String dashboard() {
        return "forward:/index.html";
    }
}
