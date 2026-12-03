package io.github.iamsbbushi.pocketagent;
interface IAndroidBuildService {
    String build(String project);
    void cancel();
}
