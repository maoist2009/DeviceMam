package com.bintianqi.owndroid;

import android.os.Bundle;

interface IActivationService {
    Bundle execute(String command) = 1;
    Bundle activateDeviceOwner() = 2;
    Bundle activateDeviceOwnerForPackage(String packageName) = 3;
    Bundle inspectEnvironment() = 4;
    Bundle removeUser(int userId) = 5;
    Bundle activateDeviceOwnerWithOptions(String packageName, in Bundle options) = 6;
    void destroy() = 16777114;
}
