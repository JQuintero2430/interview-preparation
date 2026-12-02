module plugin.blocklist {
    requires app.api;
    requires text.format; // version 1.0, bundled in this plugin's directory

    // The provider's package is neither exported nor opened: ServiceLoader instantiates it anyway.
    provides dev.interview.javalanguage.m07.ex3.api.Plugin with plugin.blocklist.internal.BlocklistCheck;
}
