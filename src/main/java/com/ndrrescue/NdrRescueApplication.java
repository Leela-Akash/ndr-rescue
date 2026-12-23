package com.ndrrescue;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class NdrRescueApplication {

    public static void main(String[] args) {
        SpringApplication.run(NdrRescueApplication.class, args);
    }
}
