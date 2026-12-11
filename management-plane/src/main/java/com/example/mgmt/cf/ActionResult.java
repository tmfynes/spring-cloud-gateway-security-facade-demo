package com.example.mgmt.cf;

/** Outcome of a single mutating CF operation; never carries secrets. */
public record ActionResult(boolean ok, String summary, String error) {

    public static ActionResult ok(String summary) {
        return new ActionResult(true, summary, null);
    }

    public static ActionResult failed(String summary, String error) {
        return new ActionResult(false, summary, error);
    }
}
