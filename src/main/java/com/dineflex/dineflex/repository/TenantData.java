package com.dineflex.dineflex.repository;

import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.QueueEntry;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

@Repository
public class TenantData {
    private final MongoTemplate mongo;

    public TenantData(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    public <T> T get(String tenant, String id, Class<T> type) {
        return one(tenant, where("_id").is(id), type).orElseThrow(Problem::missing);
    }

    public <T> Optional<T> one(String tenant, Criteria criteria, Class<T> type) {
        return Optional.ofNullable(mongo.findOne(scope(tenant, criteria), type));
    }

    public <T> List<T> list(String tenant, Criteria criteria, Sort sort, int limit, Class<T> type) {
        var query = scope(tenant, criteria).with(sort);
        if (limit > 0) query.limit(limit);
        return mongo.find(query, type);
    }

    public <T> boolean exists(String tenant, Criteria criteria, Class<T> type) {
        return mongo.exists(scope(tenant, criteria), type);
    }

    public <T> long count(String tenant, Criteria criteria, Class<T> type) {
        return mongo.count(scope(tenant, criteria), type);
    }

    public <T> T insert(T document) { return mongo.insert(document); }

    public <T> T save(T document) { return mongo.save(document); }

    public Stream<QueueReportEntry> queueReportEntries(String tenant, String start, String end,
                                                       Instant legacyStart, Instant legacyEnd) {
        var criteria = new Criteria().orOperator(where("businessDay").gte(start).lte(end),
                where("businessDay").is(null).and("createdAt").gte(legacyStart).lt(legacyEnd));
        var report = scope(tenant, criteria);
        report.fields().exclude("_id").include("guests", "active", "status", "createdAt", "businessDay",
                "history.status", "history.at", "history.actor");
        return mongo.stream(report, QueueReportEntry.class, "queue_entries");
    }

    public record QueueReportEntry(int guests, boolean active, QueueEntry.Status status, Instant createdAt,
                                   String businessDay, List<QueueReportAction> history) {}

    public record QueueReportAction(QueueEntry.Status status, Instant at, String actor) {}

    private Query scope(String tenant, Criteria criteria) {
        if (tenant == null || tenant.isBlank()) throw Problem.denied();
        var query = query(where("restaurantId").is(tenant));
        if (criteria != null) query.addCriteria(criteria);
        return query;
    }
}
