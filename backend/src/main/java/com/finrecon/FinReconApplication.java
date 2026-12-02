package com.finrecon;

import com.finrecon.config.AppProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AppProperties.class)
public class FinReconApplication {

    public static void main(String[] args) {
        SpringApplication.run(FinReconApplication.class, args);
    }
}
