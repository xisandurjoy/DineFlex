package com.dineflex.dineflex.config;

import com.dineflex.dineflex.security.LocalDemoAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;

@Configuration
public class MongoConfig {
    @Bean
    MongoTransactionManager mongoTransactionManager(MongoDatabaseFactory factory, Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("online-demo"))
                && (!LocalDemoAccess.onlineEnabled(environment)
                || !LocalDemoAccess.ONLINE_DATABASE.equals(factory.getMongoDatabase().getName()))) {
            throw new IllegalStateException("The online-demo profile requires only the dineflex_online_demo database and cannot run with a production profile.");
        }
        return new MongoTransactionManager(factory);
    }
}
