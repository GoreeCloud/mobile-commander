package com.goreecloud.mobilecommander.core;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Collections;
import static com.goreecloud.mobilecommander.core.DiagnosticPolicy.*;
import static com.goreecloud.mobilecommander.core.DiagnosticPolicy.Capability.*;
import static com.goreecloud.mobilecommander.core.DiagnosticPolicy.Decision.*;

public final class DiagnosticPolicyTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = START.plusSeconds(60);
    private static final String DEVICE = "test-device";
    private static final String PRINCIPAL = "test-client";
    private static int passed;
    private static Grant grant(boolean revoked) {
        return new Grant(DEVICE, PRINCIPAL, EnumSet.of(BATTERY_STATUS), START, END, revoked);
    }
    private static Request request(Capability capability) {
        return new Request(DEVICE, PRINCIPAL, capability);
    }
    private static void expect(String name, Decision expected, Decision actual) {
        if (expected != actual) throw new AssertionError(name + ": expected " + expected + ", got " + actual);
        passed++;
    }
    private static void invalid(String name, Runnable call) {
        try { call.run(); } catch (IllegalArgumentException | NullPointerException e) { passed++; return; }
        throw new AssertionError(name + ": invalid input accepted");
    }
    public static void main(String[] args) {
        Grant g = grant(false);
        Request r = request(BATTERY_STATUS);
        expect("start inclusive", ALLOW, evaluate(r,g,DEVICE,START,true));
        expect("last instant", ALLOW, evaluate(r,g,DEVICE,END.minusNanos(1),true));
        expect("expiry exclusive", EXPIRED, evaluate(r,g,DEVICE,END,true));
        expect("after expiry", EXPIRED, evaluate(r,g,DEVICE,END.plusSeconds(1),true));
        expect("future grant", NOT_YET_VALID, evaluate(r,g,DEVICE,START.minusNanos(1),true));
        expect("local stop", LOCAL_ACCESS_DISABLED, evaluate(r,g,DEVICE,START,false));
        expect("revoked", GRANT_REVOKED, evaluate(r,grant(true),DEVICE,START,true));
        expect("other scope", SCOPE_DENIED, evaluate(request(STORAGE_SUMMARY),g,DEVICE,START,true));
        expect("other principal", PRINCIPAL_MISMATCH, evaluate(new Request(DEVICE,"other",BATTERY_STATUS),g,DEVICE,START,true));
        expect("other target", DEVICE_MISMATCH, evaluate(new Request("other",PRINCIPAL,BATTERY_STATUS),g,DEVICE,START,true));
        expect("other local device", DEVICE_MISMATCH, evaluate(r,g,"other",START,true));
        expect("other grant device", DEVICE_MISMATCH, evaluate(r,new Grant("other",PRINCIPAL,EnumSet.of(BATTERY_STATUS),START,END,false),DEVICE,START,true));
        expect("missing request", INVALID_REQUEST, evaluate(null,g,DEVICE,START,true));
        expect("missing grant", INVALID_REQUEST, evaluate(r,null,DEVICE,START,true));
        expect("missing time", INVALID_REQUEST, evaluate(r,g,DEVICE,null,true));
        expect("invalid local id", INVALID_REQUEST, evaluate(r,g,"",START,true));
        expect("empty scope", SCOPE_DENIED, evaluate(r,new Grant(DEVICE,PRINCIPAL,Collections.emptySet(),START,END,false),DEVICE,START,true));
        EnumSet<Capability> mutable = EnumSet.of(BATTERY_STATUS);
        Grant immutable = new Grant(DEVICE,PRINCIPAL,mutable,START,END,false);
        mutable.add(STORAGE_SUMMARY); mutable.remove(BATTERY_STATUS);
        expect("scope cannot expand", SCOPE_DENIED, evaluate(request(STORAGE_SUMMARY),immutable,DEVICE,START,true));
        expect("scope snapshot", ALLOW, evaluate(r,immutable,DEVICE,START,true));
        invalid("reversed time", () -> new Grant(DEVICE,PRINCIPAL,mutable,END,START,false));
        invalid("zero interval", () -> new Grant(DEVICE,PRINCIPAL,mutable,START,START,false));
        invalid("null scope", () -> new Grant(DEVICE,PRINCIPAL,null,START,END,false));
        invalid("null capability", () -> request(null));
        invalid("invalid identifier", () -> new Request("../escape",PRINCIPAL,BATTERY_STATUS));
        invalid("newline id", () -> new Request(DEVICE,"test\nclient",BATTERY_STATUS));
        invalid("null principal", () -> new Request(DEVICE,null,BATTERY_STATUS));
        invalid("empty id", () -> new Request("",PRINCIPAL,BATTERY_STATUS));
        System.out.println("PASS: " + passed + " deterministic policy cases");
    }
}
