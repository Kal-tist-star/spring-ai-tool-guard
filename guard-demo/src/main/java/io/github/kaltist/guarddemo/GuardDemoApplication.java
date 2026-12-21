package io.github.kaltist.guarddemo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Demo application: a scripted chat model drives real Spring AI tool callbacks that are
 * wrapped by spring-ai-tool-guard. No external LLM is needed, so the demo is deterministic.
 */
@SpringBootApplication
public class GuardDemoApplication {

    public static void main(String[] args) {
        SpringApplication.run(GuardDemoApplication.class, args);
    }
}
