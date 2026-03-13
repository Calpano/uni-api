package com.calpano.uniapi.model.param;

public non-sealed interface Positional extends Parameter {
    int position();
    ArgumentType type();
}
