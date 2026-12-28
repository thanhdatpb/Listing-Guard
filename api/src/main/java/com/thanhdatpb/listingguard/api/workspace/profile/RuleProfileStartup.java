package com.thanhdatpb.listingguard.api.workspace.profile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Makes the profile of every project that has none when the application starts with the profiles on (ADR-067 §5); runs after the move into projects. */
@Component
@Profile("!catalog-shadow")
@RuleProfilesEnabled
@Order(100)
public class RuleProfileStartup implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RuleProfileStartup.class);

    private final RuleProfileSeeder seeder;

    public RuleProfileStartup(RuleProfileSeeder seeder) {
        this.seeder = seeder;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int made = seeder.ensureAll();
            if (made > 0) {
                log.info("Rule profiles: {} projects got their profile", made);
            }
        } catch (RuntimeException e) {
            // the first read of a project does the same; a failure here must not stop the application
            log.warn("The start-up pass of the rule profiles failed ({}); each project is seeded when it is first read", e.getClass().getSimpleName());
        }
    }
}
