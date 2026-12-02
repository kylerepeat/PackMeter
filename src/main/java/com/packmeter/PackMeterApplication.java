package com.packmeter;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class PackMeterApplication {

    public static void main(String[] args) {
        SpringApplication.run(PackMeterApplication.class, args);
    }
}
