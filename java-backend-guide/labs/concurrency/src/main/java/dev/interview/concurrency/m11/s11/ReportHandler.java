package dev.interview.concurrency.m11.s11;

// The business code at the end of the chain (M11 §11): it reads the tenant from TenantContext instead of taking it as
// a parameter, which is the convenience ThreadLocal is used for, and the reason it trusts whatever value is there.
public final class ReportHandler implements RequestHandler {

    @Override
    public String handle(Request request) {
        String tenant = TenantContext.current().orElse("<no tenant>");
        return "report " + request.path() + " for " + tenant;
    }
}
