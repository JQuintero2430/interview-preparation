module app.host {
    requires transitive app.api; // OrderChecks' public methods use Plugin, Order and Verdict

    exports dev.interview.javalanguage.m07.ex3.host;

    uses dev.interview.javalanguage.m07.ex3.api.Plugin; // without it, ServiceLoader.load(layer, Plugin.class) throws ServiceConfigurationError
}
