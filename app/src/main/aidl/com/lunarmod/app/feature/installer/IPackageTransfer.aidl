package com.lunarmod.app.feature.installer;

import android.os.ParcelFileDescriptor;

interface IPackageTransfer {
    int checkDestination(int expectedUid, String destinationRelPath, boolean createIfMissing) = 0;
    String probeDestination(int expectedUid, String destinationRelPath, boolean createIfMissing, boolean verifyWrite) = 1;
    boolean fileExists(int expectedUid, String destinationRelPath, String relativePath) = 2;
    void readFileToFd(int expectedUid, String destinationRelPath, String relativePath, in ParcelFileDescriptor destination, long maxBytes) = 3;
    void writeFileFromFd(int expectedUid, String destinationRelPath, String relativePath, in ParcelFileDescriptor source, long expectedBytes) = 4;
    boolean deleteFileAndPrune(int expectedUid, String destinationRelPath, String relativePath) = 5;
    void destroy() = 16777114;
}
