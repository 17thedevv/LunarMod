package com.lunarmod.app.feature.installer;

import android.os.ParcelFileDescriptor;

interface IPackageTransfer {
    int checkWorkspace(int expectedUid, String workspacePrefix, String workspaceId) = 0;
    boolean fileExists(int expectedUid, String workspacePrefix, String workspaceId, String relativePath) = 1;
    void readFileToFd(int expectedUid, String workspacePrefix, String workspaceId, String relativePath, in ParcelFileDescriptor destination) = 2;
    void writeFileFromFd(int expectedUid, String workspacePrefix, String workspaceId, String relativePath, in ParcelFileDescriptor source, long expectedBytes) = 3;
    boolean deleteFileAndPrune(int expectedUid, String workspacePrefix, String workspaceId, String relativePath) = 4;
    void destroy() = 16777114;
}
