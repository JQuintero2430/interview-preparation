package dev.interview.jvm.m08.s07;

import java.util.List;

// The class §7 reaches through reflection and method handles: a method with primitive parameters and result, a
// generic return type, a method that throws, a private method and a final field.
public class Invoice {

    private final String customer;
    private long totalCents;

    public Invoice(String customer) {
        this.customer = customer;
    }

    public String customer() {
        return customer;
    }

    public long totalCents() {
        return totalCents;
    }

    public long addLine(int quantity, long unitCents) {
        totalCents += quantity * unitCents;
        return totalCents;
    }

    public List<String> tags() {
        return List.of("customer:" + customer);
    }

    public void cancel() {
        throw new IllegalStateException("invoice for " + customer + " is already paid");
    }

    private String auditTag() {
        return "audit:" + customer;
    }
}
