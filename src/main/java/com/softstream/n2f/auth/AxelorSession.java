package com.softstream.n2f.auth;

public record AxelorSession(long userId, String login, String jsessionId, String csrf) {}
