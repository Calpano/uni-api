package com.calpano.uniapi.model.param;

import java.util.List;

public interface SecretType extends StringType {
    List<SecretDelivery> delivery();
}
