package com.thanhdatpb.listingguard.api;

import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
// The workspace reads the settings of the Console, so every process needs them bound, also a job without a web server.
@EnableConfigurationProperties(ConsoleProperties.class)
public class ListingGuardApplication {

    public static void main(String[] args) {
        SpringApplication.run(ListingGuardApplication.class, args);
    }
}
