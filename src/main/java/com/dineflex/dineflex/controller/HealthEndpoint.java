package com.dineflex.dineflex.controller;

import com.mongodb.MongoException;
import org.bson.Document;
import org.springframework.dao.DataAccessException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
public class HealthEndpoint {
    private final MongoTemplate mongo;

    public HealthEndpoint(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        try {
            mongo.getDb().withTimeout(2, TimeUnit.SECONDS).runCommand(new Document("ping", 1));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "UP"));
        } catch (MongoException | DataAccessException unavailable) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
                    .body(Map.of("status", "DOWN"));
        }
    }
}
