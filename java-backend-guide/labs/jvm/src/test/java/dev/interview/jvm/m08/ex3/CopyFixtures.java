package dev.interview.jvm.m08.ex3;

// Source records and target beans shared by the Ex08.3 tests. Every type is public with public members, because
// the copiers use only what any caller may use: public methods of public classes, and no setAccessible.
public final class CopyFixtures {

    private CopyFixtures() {}

    // internalId has no setter in OrderForm, so it is skipped and reported.
    public record Order(
            String sku, int quantity, long amountMinor, String couponCode, boolean gift, String internalId) {}

    // A JavaBean: public no-arg constructor, one setter per property. Some parameter types differ from the
    // component types on purpose: int into Integer (boxing), String into CharSequence (a supertype).
    public static final class OrderForm {

        private String sku;
        private Integer quantity;
        private long amountMinor;
        private CharSequence couponCode;
        private boolean gift;

        public String getSku() {
            return sku;
        }

        public void setSku(String sku) {
            this.sku = sku;
        }

        public Integer getQuantity() {
            return quantity;
        }

        public void setQuantity(Integer quantity) {
            this.quantity = quantity;
        }

        public long getAmountMinor() {
            return amountMinor;
        }

        public void setAmountMinor(long amountMinor) {
            this.amountMinor = amountMinor;
        }

        public CharSequence getCouponCode() {
            return couponCode;
        }

        public void setCouponCode(CharSequence couponCode) {
            this.couponCode = couponCode;
        }

        public boolean isGift() {
            return gift;
        }

        public void setGift(boolean gift) {
            this.gift = gift;
        }
    }

    // A String component whose setter takes an Integer.
    public record TextQuantity(String quantity) {}

    // A boxed component whose setter takes a primitive: a null could not be unboxed.
    public record BoxedCount(Integer count) {}

    public record Count(int count) {}

    public static final class CountForm {

        private int count;

        public int getCount() {
            return count;
        }

        // Rejects non-positive counts, so the tests can see how each copier reports a setter's exception.
        public void setCount(int count) {
            if (count <= 0) {
                throw new IllegalArgumentException("count must be positive: " + count);
            }
            this.count = count;
        }
    }

    public static final class OverloadedForm {

        public void setCount(int count) {}

        public void setCount(String count) {}
    }

    public static final class NoDefaultConstructorForm {

        public NoDefaultConstructorForm(int count) {}

        public void setCount(int count) {}
    }

    public record Credentials(String user, String secret) {}

    // setSecret is private: a copier that called setAccessible could use it, a correct one reports it.
    public static final class CredentialsForm {

        private String user;
        private String secret;

        public String getUser() {
            return user;
        }

        public void setUser(String user) {
            this.user = user;
        }

        public String getSecret() {
            return secret;
        }

        private void setSecret(String secret) {
            this.secret = secret;
        }
    }
}
