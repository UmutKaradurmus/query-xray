package dev.karadurmus.queryxray;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class QueryXrayApplication {

    public static void main(String[] args) {
        SpringApplication.run(QueryXrayApplication.class, args);
    }
}
