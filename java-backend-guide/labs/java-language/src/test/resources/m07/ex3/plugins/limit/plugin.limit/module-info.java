module plugin.limit {
    requires app.api; // no "requires app.model": app.api passes it on
    requires text.format; // version 2.0, bundled in this plugin's directory

    provides dev.interview.javalanguage.m07.ex3.api.Plugin with plugin.limit.LimitCheck;

    opens plugin.limit to app.host; // deep reflection for the host only; nothing is exported
}
