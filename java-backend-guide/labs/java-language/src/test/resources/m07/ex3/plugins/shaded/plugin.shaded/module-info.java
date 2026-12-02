module plugin.shaded {
    requires app.api;

    provides dev.interview.javalanguage.m07.ex3.api.Plugin with plugin.shaded.ShadedCheck;
}
