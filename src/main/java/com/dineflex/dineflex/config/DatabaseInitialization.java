package com.dineflex.dineflex.config;

import org.bson.Document;
import com.mongodb.MongoCommandException;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;


import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Indexes.ascending;

@Component
@org.springframework.core.annotation.Order(10)
@ConditionalOnProperty(name = "app.initialize", havingValue = "true", matchIfMissing = true)
public class DatabaseInitialization implements ApplicationRunner {
    private final MongoTemplate mongo;
    public DatabaseInitialization(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public void run(ApplicationArguments args) {
        Document topology = mongo.executeCommand(new Document("hello", 1));
        if (!topology.containsKey("setName") && !"isdbgrid".equals(topology.getString("msg"))) {
            throw new IllegalStateException("DineFlex requires a MongoDB replica set or Atlas cluster for transactions.");
        }

        unique("restaurants", "restaurant_slug", "slug");
        unique("users", "staff_email", "email");
        unique("queue_entries", "tenant_queue_daily_serial", "restaurantId", "businessDay", "serial");
        // Install the replacement before retiring the legacy index. Entries without a business day remain unique.
        try {
            mongo.getCollection("queue_entries").dropIndex("tenant_queue_serial");
        } catch (MongoCommandException failure) {
            if (failure.getErrorCode() != 27) throw failure; // Index not found.
        }
        unique("queue_entries", "tenant_queue_tracking", "restaurantId", "trackingHash");
        uniqueActive("queue_entries", "tenant_active_phone", "phone");
        index("queue_entries", "tenant_queue_status", "restaurantId", "status", "serial");
        index("queue_entries", "tenant_queue_date", "restaurantId", "createdAt");
    }

    private void unique(String collection, String name, String... fields) {
        mongo.getCollection(collection).createIndex(ascending(fields),
                new com.mongodb.client.model.IndexOptions().name(name).unique(true));
    }

    private void index(String collection, String name, String... fields) {
        mongo.getCollection(collection).createIndex(ascending(fields),
                new com.mongodb.client.model.IndexOptions().name(name));
    }

    private void uniqueActive(String collection, String name, String field) {
        mongo.getCollection(collection).createIndex(ascending("restaurantId", field),
                new com.mongodb.client.model.IndexOptions().name(name).unique(true).partialFilterExpression(eq("active", true)));
    }
}
