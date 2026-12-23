package dev.interview.concurrency.m12.s03;

import java.util.Map;

// M12 §3: where RoutingTable loads its routes from (a configuration service, a database table). Tenant id → backend.
@FunctionalInterface
public interface RouteSource {

    Map<String, String> load();
}
