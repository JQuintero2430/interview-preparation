package dev.interview.javalanguage.m07.ex3.api;

import dev.interview.javalanguage.m07.ex3.model.Order;
import dev.interview.javalanguage.m07.ex3.model.Verdict;

// The service interface: plugin modules declare "provides Plugin with …", the host declares "uses Plugin".
// Its signatures use app.model's types, which is why app.api requires app.model transitively.
public interface Plugin {

    String name();

    Verdict check(Order order);
}
