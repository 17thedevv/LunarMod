Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.IO.Compression

$repositoryRoot = Split-Path -Parent $PSScriptRoot
$assetsRoot = Join-Path $repositoryRoot 'app/src/main/assets'
$assets = @(
    @{ id = 'hao-lam-gio-rang'; sheet = 'phase2/hero-skin-variants.png'; cell = 0; columns = 2; rows = 2 },
    @{ id = 'hao-lam-vet-lam'; sheet = 'phase2/hero-skin-variants.png'; cell = 1; columns = 2; rows = 2 },
    @{ id = 'hao-lam-binh-minh'; sheet = 'phase2/hero-skin-variants.png'; cell = 2; columns = 2; rows = 2 },
    @{ id = 'hao-lam-dem-rung'; sheet = 'phase2/hero-skin-variants.png'; cell = 3; columns = 2; rows = 2 },
    @{ id = 'ky-son-cu-thach'; sheet = 'phase2/hero-portraits.png'; cell = 1; columns = 3; rows = 2 },
    @{ id = 'tich-duong-ho-phach'; sheet = 'phase2/hero-portraits.png'; cell = 2; columns = 3; rows = 2 },
    @{ id = 'lam-thu-nguyet-minh'; sheet = 'phase2/hero-portraits.png'; cell = 3; columns = 3; rows = 2 },
    @{ id = 'moc-chi-vuon-suong'; sheet = 'phase2/hero-portraits.png'; cell = 4; columns = 3; rows = 2 },
    @{ id = 'van-hao-thiet-trieu'; sheet = 'phase2/hero-portraits.png'; cell = 5; columns = 3; rows = 2 }
)

$packageDirectory = Join-Path $assetsRoot 'packages/phase2'
New-Item -ItemType Directory -Force -Path $packageDirectory | Out-Null
foreach ($asset in $assets) {
    $sourcePath = Join-Path $assetsRoot $asset.sheet
    $source = [System.Drawing.Bitmap]::new($sourcePath)
    try {
        if (($source.Width % $asset.columns) -ne 0 -or ($source.Height % $asset.rows) -ne 0) {
            throw "Unexpected sprite sheet dimensions: $sourcePath"
        }
        $tileWidth = [int]($source.Width / $asset.columns)
        $tileHeight = [int]($source.Height / $asset.rows)
        $tileX = ($asset.cell % $asset.columns) * $tileWidth
        $tileY = [int][Math]::Floor($asset.cell / $asset.columns) * $tileHeight
        $tile = [System.Drawing.Bitmap]::new($tileWidth, $tileHeight)
        try {
            $graphics = [System.Drawing.Graphics]::FromImage($tile)
            try {
                $graphics.DrawImage($source, [System.Drawing.Rectangle]::new(0, 0, $tileWidth, $tileHeight),
                    [System.Drawing.Rectangle]::new($tileX, $tileY, $tileWidth, $tileHeight),
                    [System.Drawing.GraphicsUnit]::Pixel)
            } finally { $graphics.Dispose() }
            $imageStream = [System.IO.MemoryStream]::new()
            try {
                $tile.Save($imageStream, [System.Drawing.Imaging.ImageFormat]::Png)
                $imageBytes = $imageStream.ToArray()
            } finally { $imageStream.Dispose() }
        } finally { $tile.Dispose() }
    } finally { $source.Dispose() }

    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $imageHash = [Convert]::ToHexString($sha.ComputeHash($imageBytes)).ToLowerInvariant() }
    finally { $sha.Dispose() }
    $manifest = [ordered]@{
        packageId = $asset.id
        schemaVersion = 1
        packageVersion = '1.0.0'
        targetId = 'lunarmod-preview'
        compatibleTargetVersions = @('1.0.0')
        minimumAndroidApi = 26
        resources = @(@{ id = 'preview'; path = 'resources/preview.png'; type = 'TEXTURE'; sizeBytes = $imageBytes.Length; sha256 = $imageHash; dependencies = @() })
        provenance = @{ creator = 'LunarMod project via OpenAI ImageGen'; owner = 'LunarMod'; sourceUri = 'https://github.com/17thedevv/LunarMod'; authorizationRef = 'phase-2-original-synthetic-art' }
        license = @{ spdxId = 'CC0-1.0'; termsUri = 'https://creativecommons.org/publicdomain/zero/1.0/' }
    } | ConvertTo-Json -Compress -Depth 8

    $packagePath = Join-Path $packageDirectory "$($asset.id).lmpkg"
    $stream = [System.IO.File]::Open($packagePath, [System.IO.FileMode]::Create, [System.IO.FileAccess]::ReadWrite, [System.IO.FileShare]::None)
    try {
        $archive = [System.IO.Compression.ZipArchive]::new($stream, [System.IO.Compression.ZipArchiveMode]::Create, $true)
        try {
            foreach ($entry in @(
                @{ name = 'manifest.json'; bytes = [System.Text.Encoding]::UTF8.GetBytes($manifest) },
                @{ name = 'resources/preview.png'; bytes = $imageBytes }
            )) {
                $zipEntry = $archive.CreateEntry($entry.name, [System.IO.Compression.CompressionLevel]::Optimal)
                $zipEntry.LastWriteTime = [DateTimeOffset]::new(1980, 1, 1, 0, 0, 0, [TimeSpan]::Zero)
                $entryStream = $zipEntry.Open()
                try { $entryStream.Write($entry.bytes, 0, $entry.bytes.Length) }
                finally { $entryStream.Dispose() }
            }
        } finally { $archive.Dispose() }
    } finally { $stream.Dispose() }
    Write-Output "$($asset.id) $((Get-Item -LiteralPath $packagePath).Length) bytes $imageHash"
}

$catalogPath = Join-Path $assetsRoot 'phase2/heroes.json'
$catalog = Get-Content -Raw -LiteralPath $catalogPath | ConvertFrom-Json
foreach ($skin in $catalog.skins) {
    if ($null -ne $skin.packageReference) {
        $relativePackagePath = $skin.packageReference.Replace('/', [System.IO.Path]::DirectorySeparatorChar)
        $skin.packageSize = (Get-Item -LiteralPath (Join-Path $assetsRoot $relativePackagePath)).Length
    }
}
$catalog | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $catalogPath -Encoding utf8
