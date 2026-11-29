module shop.billing {
    requires transitive shop.money; // Money appears in the exported API, so readers of shop.billing get it too
    requires shop.mapper; // used only inside this module

    exports shop.billing.api; // the public API: compile-time and run-time access to public types
    opens shop.billing.model to shop.mapper; // deep reflection, at run time only, for the mapper only
    // shop.billing.internal is neither exported nor opened: strongly encapsulated
}
