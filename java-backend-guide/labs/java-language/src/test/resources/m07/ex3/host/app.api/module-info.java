module app.api {
    requires transitive app.model; // Plugin's methods take Order and return Verdict, so readers of app.api need them

    exports dev.interview.javalanguage.m07.ex3.api;
}
