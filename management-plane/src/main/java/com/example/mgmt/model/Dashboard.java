package com.example.mgmt.model;

import java.util.List;

public record Dashboard(
    String mode,
    AppStatus echoServer,
    GatewayStatus gateway,
    List<PolicyView> policies,
    CutoverStatus cutover
) {
}
