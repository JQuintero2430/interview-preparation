package dev.interview.jvm.m10.s06;

// Child main for the recording-contents test: a service that reads a secret from a system property and an
// environment variable at start-up, does a little work and exits. The test starts it with a JFR recording.
public final class ConfiguredService {

    private ConfiguredService() {}

    public static void main(String[] args) {
        boolean configured =
                System.getProperty("orders.db.password") != null && System.getenv("ORDERS_API_TOKEN") != null;
        System.out.println("configured " + configured + ", quote " + PricingWork.quote(1_000_000));
    }
}
