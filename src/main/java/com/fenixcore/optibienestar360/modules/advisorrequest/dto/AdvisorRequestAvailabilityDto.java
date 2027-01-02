package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

/** {@code true} when an account already uses that email / that cédula: the person should sign in instead. */
public record AdvisorRequestAvailabilityDto(boolean emailTaken, boolean documentTaken) {}
