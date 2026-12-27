"""Shared UnityPy inventory and comparison helpers for the texture editor and probe."""

import hashlib

import UnityPy
from UnityPy.files import BundleFile, SerializedFile


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def read_bundle(data):
    bundle, = UnityPy.load(data).files.values()
    if not isinstance(bundle, BundleFile):
        raise ValueError("Expected a single Unity AssetBundle")
    return bundle


def inventory(bundle):
    return {
        (name, obj.path_id, obj.type.name): obj
        for name, entry in bundle.files.items()
        if isinstance(entry, SerializedFile)
        for obj in entry.objects.values()
    }


def external_tables(bundle):
    return {
        name: [(item.path, item.type, item.guid) for item in entry.externals]
        for name, entry in bundle.files.items() if isinstance(entry, SerializedFile)
    }


def member_hashes(bundle):
    return {
        name: sha256(entry.bytes) for name, entry in bundle.files.items()
        if not isinstance(entry, SerializedFile)
    }


def describe(texture):
    stream = texture.m_StreamData
    return {
        "name": texture.m_Name, "width": texture.m_Width, "height": texture.m_Height,
        "format": int(texture.m_TextureFormat), "mipCount": texture.m_MipCount,
        "completeImageSize": texture.m_CompleteImageSize,
        "inlineBytes": len(texture.image_data),
        "stream": {"path": stream.path, "offset": stream.offset, "size": stream.size} if stream else None,
    }
