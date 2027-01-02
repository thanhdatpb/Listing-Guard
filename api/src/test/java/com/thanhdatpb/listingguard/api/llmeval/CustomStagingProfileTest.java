package com.thanhdatpb.listingguard.api.llmeval;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** The staging commands of AI-INT04 need the application to start with their profile and no web server. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("ai-custom-staging")
@Import(TestcontainersConfig.class)
class CustomStagingProfileTest {

    @Autowired ApplicationContext context;

    @Test
    void theStagingProfileStartsWithBothOperatorCommands() {
        assertThat(context.getBeansOfType(ApplicationRunner.class)).containsKeys("customEvaluationRunner", "customLlmSmoke");
    }
}
