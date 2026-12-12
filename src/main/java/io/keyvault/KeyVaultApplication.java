package io.keyvault;

import io.keyvault.config.AppProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(AppProperties.class)
public class KeyVaultApplication {

    public static void main(String[] args) {
        SpringApplication.run(KeyVaultApplication.class, args);
    }
}
