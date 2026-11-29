module shop.app {
    requires shop.billing; // no "requires shop.money": shop.billing passes it on with requires transitive

    exports shop.app;
}
