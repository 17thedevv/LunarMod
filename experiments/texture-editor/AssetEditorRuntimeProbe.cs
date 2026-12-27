// Copy into Assets/Editor in a disposable Unity project.
using System;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using UnityEditor;
using UnityEngine;

public static class AssetEditorRuntimeProbe
{
    private const string AssetDirectory = "Assets/AssetRuntimeProbe";
    private const string Prefab = "assets/assetruntimeprobe/preview.prefab";

    public static void Prepare()
    {
        string directory = RequiredEnvironment("LUNARMOD_UNITY_PROBE");
        Directory.CreateDirectory(directory);
        Directory.CreateDirectory(AssetDirectory);
        string imagePath = AssetDirectory + "/Original.png";
        var image = new Texture2D(128, 128, TextureFormat.RGB24, false);
        var pixels = new Color32[128 * 128];
        for (int y = 0; y < 128; y++)
        for (int x = 0; x < 128; x++)
            pixels[y * 128 + x] = ((x / 16 + y / 16) % 2 == 0)
                ? new Color32(215, 185, 50, 255) : new Color32(30, 38, 82, 255);
        image.SetPixels32(pixels);
        image.Apply();
        File.WriteAllBytes(imagePath, image.EncodeToPNG());
        UnityEngine.Object.DestroyImmediate(image);
        AssetDatabase.ImportAsset(imagePath, ImportAssetOptions.ForceSynchronousImport);
        var importer = (TextureImporter)AssetImporter.GetAtPath(imagePath);
        importer.mipmapEnabled = false;
        importer.alphaSource = TextureImporterAlphaSource.None;
        importer.SetPlatformTextureSettings(new TextureImporterPlatformSettings {
            name = "Standalone", overridden = true, format = TextureImporterFormat.DXT1, maxTextureSize = 128,
        });
        importer.SaveAndReimport();

        var material = new Material(Shader.Find("Unlit/Texture")) {
            mainTexture = AssetDatabase.LoadAssetAtPath<Texture2D>(imagePath),
        };
        AssetDatabase.CreateAsset(material, AssetDirectory + "/Preview.mat");
        var quad = GameObject.CreatePrimitive(PrimitiveType.Quad);
        quad.GetComponent<Renderer>().sharedMaterial = material;
        PrefabUtility.SaveAsPrefabAsset(quad, AssetDirectory + "/Preview.prefab");
        UnityEngine.Object.DestroyImmediate(quad);
        var manifest = BuildPipeline.BuildAssetBundles(directory, new[] {
            new AssetBundleBuild { assetBundleName = "preview.assetbundle", assetNames = new[] { AssetDirectory + "/Preview.prefab" } },
        }, BuildAssetBundleOptions.ChunkBasedCompression | BuildAssetBundleOptions.ForceRebuildAssetBundle,
            BuildTarget.StandaloneWindows64);
        if (manifest == null) throw new InvalidOperationException("Unity could not build the probe bundle.");
        Debug.Log("LUNAR_TEXTURE_PROBE_PREPARED " + Hash(File.ReadAllBytes(Path.Combine(directory, "preview.assetbundle"))));
    }

    public static void Verify()
    {
        string directory = RequiredEnvironment("LUNARMOD_UNITY_PROBE");
        Frame original = Render(directory, "baseline", RequiredEnvironment("LUNARMOD_BASELINE_BUNDLE"));
        Frame edited = Render(directory, "edited", RequiredEnvironment("LUNARMOD_EDITED_BUNDLE"));
        Frame restored = Render(directory, "restored", RequiredEnvironment("LUNARMOD_RESTORED_BUNDLE"));
        SaveReport(directory, Prefab, original, edited, restored);
    }

    private static void SaveReport(string directory, string address, Frame original, Frame edited, Frame restored)
    {
        if (original.pixelSha256 == edited.pixelSha256 || original.pixelSha256 != restored.pixelSha256 ||
            original.bundleSha256 == edited.bundleSha256 || original.bundleSha256 != restored.bundleSha256 ||
            !original.HasSameBindings(edited) || !original.HasSameBindings(restored))
            throw new InvalidOperationException("Renderer change, binding or restore did not match the expected probe results.");
        File.WriteAllText(Path.Combine(directory, "unity-runtime.json"), JsonUtility.ToJson(new Report {
            unityVersion = Application.unityVersion, graphics = SystemInfo.graphicsDeviceType.ToString(),
            prefab = address, slot = "_MainTex", original = original, edited = edited, restored = restored,
        }, true));
        Debug.Log("LUNAR_TEXTURE_PROBE_RENDERED");
    }

    public static void VerifyPublicPrefab()
    {
        string directory = RequiredEnvironment("LUNARMOD_UNITY_PROBE");
        const string address = "assets/aliengreyfinal/alienexport002.prefab";
        Frame original = Render(directory, "baseline", RequiredEnvironment("LUNARMOD_BASELINE_BUNDLE"), address);
        Frame edited = Render(directory, "edited", RequiredEnvironment("LUNARMOD_EDITED_BUNDLE"), address);
        Frame restored = Render(directory, "restored", RequiredEnvironment("LUNARMOD_RESTORED_BUNDLE"), address);
        SaveReport(directory, address, original, edited, restored);
    }

    private static Frame Render(string directory, string label, string path, string address = Prefab)
    {
        var bundle = AssetBundle.LoadFromFile(path);
        if (bundle == null) throw new InvalidOperationException("Unity could not load " + label);
        var asset = bundle.LoadAsset<GameObject>(address);
        if (asset == null) throw new InvalidOperationException("Unity could not load the prefab address.");
        var instance = UnityEngine.Object.Instantiate(asset);
        var renderer = instance.GetComponentsInChildren<Renderer>().Single();
        var material = renderer.sharedMaterial;
        var mesh = renderer is SkinnedMeshRenderer skinned
            ? skinned.sharedMesh : renderer.GetComponent<MeshFilter>()?.sharedMesh;
        if (mesh == null || mesh.vertexCount == 0 || mesh.subMeshCount == 0)
            throw new InvalidOperationException("The renderer did not resolve a mesh with geometry.");
        if (material == null || material.shader == null || !material.shader.isSupported)
            throw new InvalidOperationException("The renderer did not resolve a supported material and shader.");
        var texture = material.GetTexture("_MainTex") as Texture2D;
        if (texture == null || texture.format != TextureFormat.DXT1 || texture.mipmapCount != 1)
            throw new InvalidOperationException("The renderer did not resolve the expected supported BC1 texture.");

        var cameraObject = new GameObject("ProbeCamera");
        var bounds = renderer.bounds;
        float radius = Mathf.Max(0.3f, bounds.extents.magnitude);
        Vector3 direction = address == Prefab ? Vector3.back : new Vector3(0.3f, 0.15f, -1).normalized;
        cameraObject.transform.position = bounds.center + radius * direction * 4;
        cameraObject.transform.LookAt(bounds.center);
        var camera = cameraObject.AddComponent<Camera>();
        camera.orthographic = true;
        camera.orthographicSize = radius * 0.95f;
        camera.clearFlags = CameraClearFlags.SolidColor;
        camera.backgroundColor = new Color(0.05f, 0.05f, 0.05f);
        var lightObject = new GameObject("ProbeLight");
        lightObject.transform.rotation = cameraObject.transform.rotation;
        var light = lightObject.AddComponent<Light>();
        light.type = LightType.Directional;
        light.intensity = 1.3f;
        var target = new RenderTexture(256, 256, 16, RenderTextureFormat.ARGB32);
        camera.targetTexture = target;
        camera.Render();
        var previous = RenderTexture.active;
        RenderTexture.active = target;
        var capture = new Texture2D(256, 256, TextureFormat.RGB24, false);
        capture.ReadPixels(new Rect(0, 0, 256, 256), 0, 0);
        capture.Apply();
        var colors = capture.GetPixels32();
        if (colors.Distinct().Take(3).Count() < 3)
            throw new InvalidOperationException("Render contains no textured surface.");
        byte[] png = capture.EncodeToPNG();
        File.WriteAllBytes(Path.Combine(directory, label + ".png"), png);
        var frame = new Frame {
            bundleSha256 = Hash(File.ReadAllBytes(path)), renderSha256 = Hash(png),
            pixelSha256 = Hash(capture.GetRawTextureData()),
            texture = texture.name, material = material.name, shader = material.shader.name,
            textureWidth = texture.width, textureHeight = texture.height, textureFormat = texture.format.ToString(),
            mipCount = texture.mipmapCount, mesh = mesh.name, vertices = mesh.vertexCount,
            subMeshes = mesh.subMeshCount, renderer = renderer.name, rendererType = renderer.GetType().Name,
        };
        RenderTexture.active = previous;
        UnityEngine.Object.DestroyImmediate(capture);
        UnityEngine.Object.DestroyImmediate(lightObject);
        UnityEngine.Object.DestroyImmediate(cameraObject);
        UnityEngine.Object.DestroyImmediate(target);
        UnityEngine.Object.DestroyImmediate(instance);
        bundle.Unload(true);
        return frame;
    }

    private static string RequiredEnvironment(string name) => Environment.GetEnvironmentVariable(name)
        ?? throw new ArgumentException("Expected environment variable " + name);

    private static string Hash(byte[] bytes)
    {
        using (var sha = SHA256.Create())
            return BitConverter.ToString(sha.ComputeHash(bytes)).Replace("-", "").ToLowerInvariant();
    }

    [Serializable] private class Frame
    {
        public string renderSha256, pixelSha256, bundleSha256, texture, material, shader;
        public string textureFormat, mesh, renderer, rendererType;
        public int textureWidth, textureHeight, mipCount, vertices, subMeshes;

        public bool HasSameBindings(Frame other) =>
            texture == other.texture && textureFormat == other.textureFormat && mipCount == other.mipCount &&
            textureWidth == other.textureWidth && textureHeight == other.textureHeight &&
            material == other.material && shader == other.shader && mesh == other.mesh &&
            vertices == other.vertices && subMeshes == other.subMeshes &&
            renderer == other.renderer && rendererType == other.rendererType;
    }

    [Serializable] private class Report
    {
        public string unityVersion, graphics, prefab, slot;
        public Frame original, edited, restored;
    }
}
