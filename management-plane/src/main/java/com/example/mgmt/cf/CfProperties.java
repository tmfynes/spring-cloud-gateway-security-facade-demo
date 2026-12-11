package com.example.mgmt.cf;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Runtime-only CF connection settings. Never logged, never returned by the API.
 * {@code username}/{@code password} arrive via {@code cf set-env} or a bound UPS — never
 * via {@code manifest.yml} values.
 */
@ConfigurationProperties(prefix = "mgmt.cf")
public class CfProperties {

    /** "mock" or "live". */
    private String mode = "mock";
    private boolean mockFlag;
    private String api = "";
    private String login = "";
    private String org = "hermes";
    private String space = "hermes";
    private String username = "";
    private String password = "";
    private boolean skipSslValidation;
    private List<String> targetAllowlist = List.of();

    public boolean isMock() {
        return mockFlag || "mock".equalsIgnoreCase(mode);
    }

    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }

    public boolean isMockFlag() { return mockFlag; }
    public void setMockFlag(boolean mockFlag) { this.mockFlag = mockFlag; }

    public String getApi() { return api; }
    public void setApi(String api) { this.api = api; }

    public String getLogin() { return login; }
    public void setLogin(String login) { this.login = login; }

    public String getOrg() { return org; }
    public void setOrg(String org) { this.org = org; }

    public String getSpace() { return space; }
    public void setSpace(String space) { this.space = space; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public boolean isSkipSslValidation() { return skipSslValidation; }
    public void setSkipSslValidation(boolean skipSslValidation) { this.skipSslValidation = skipSslValidation; }

    public List<String> getTargetAllowlist() { return targetAllowlist; }
    public void setTargetAllowlist(List<String> targetAllowlist) { this.targetAllowlist = targetAllowlist; }

    public boolean allows(String appName) {
        return targetAllowlist.isEmpty() || targetAllowlist.contains(appName);
    }

    @Override
    public String toString() {
        // never include username/password
        return "CfProperties{mode=" + mode + ", api=" + api + ", org=" + org + ", space=" + space + "}";
    }
}
