package com.lunarmod.app.feature.fileaccess;

import android.os.ParcelFileDescriptor;

interface IFixtureTransfer {
    int copyFixture(int expectedUid, in ParcelFileDescriptor source, in ParcelFileDescriptor destination) = 0;
    String prepareSharedFixture(in byte[] original) = 1;
    int checkSharedFixture(String id) = 2;
    boolean sharedFixtureExists(String id, String slot) = 3;
    byte[] readSharedFixture(String id, String slot) = 4;
    void writeSharedFixture(String id, String slot, in byte[] bytes) = 5;
    void createSharedCopyDirectory(String id) = 6;
    void deleteSharedCopy(String id, String slot) = 7;
    void destroy() = 16777114;
}
