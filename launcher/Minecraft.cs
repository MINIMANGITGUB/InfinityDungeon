// Downloads Minecraft, its Java, Fabric and the mods listed in game/pack.json, then starts the game offline.
// This file is specific to this project; Launcher.cs is the PixelLauncher library with small changes. C# 5.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

class Minecraft {
  const string Manifest = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
  const string JavaAll = "https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";
  const string FabricMeta = "https://meta.fabricmc.net/v2/versions/loader/";
  const string Assets = "https://resources.download.minecraft.net/";

  readonly string root, game;
  readonly Action<string, float> progress;
  public volatile bool Cancel;

  public Minecraft(string launcherRoot, Action<string, float> onProgress) {
    root = Path.Combine(launcherRoot, "mc");
    game = Path.Combine(launcherRoot, "game");
    progress = onProgress;
    ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072;
    ServicePointManager.DefaultConnectionLimit = 16;
  }

  // ---- json ----
  static object Parse(string text) { return new JavaScriptSerializer { MaxJsonLength = int.MaxValue }.DeserializeObject(text.TrimStart('﻿')); }
  static Dictionary<string, object> Map(object o, string k) {
    var d = o as Dictionary<string, object>; object v;
    return d != null && d.TryGetValue(k, out v) ? v as Dictionary<string, object> : null;
  }
  static object[] Arr(object o, string k) {
    var d = o as Dictionary<string, object>; object v;
    return d != null && d.TryGetValue(k, out v) && v is object[] ? (object[])v : new object[0];
  }
  static string S(object o, string k) {
    var d = o as Dictionary<string, object>; object v;
    return d != null && d.TryGetValue(k, out v) && v != null ? Convert.ToString(v) : null;
  }

  // ---- downloading ----
  class Item { public string Url, Path, Sha1; }

  static string Sha1(string file) {
    using (var s = File.OpenRead(file)) using (var h = SHA1.Create()) return BitConverter.ToString(h.ComputeHash(s)).Replace("-", "").ToLowerInvariant();
  }

  static void Ensure(string url, string path, string sha1, bool verifyExisting = true) {
    if (File.Exists(path) && (sha1 == null || !verifyExisting || Sha1(path) == sha1)) return;
    Directory.CreateDirectory(System.IO.Path.GetDirectoryName(path));
    var part = path + ".part";
    for (int attempt = 1; ; attempt++) {
      try {
        using (var wc = new WebClient()) { wc.Headers.Add("User-Agent", "PixelLauncher"); wc.DownloadFile(url, part); }
        if (sha1 != null && Sha1(part) != sha1) throw new Exception("файл повреждён: " + System.IO.Path.GetFileName(path));
        File.Delete(path); File.Move(part, path);
        return;
      } catch {
        if (attempt >= 4) throw;
        Thread.Sleep(700 * attempt);
      }
    }
  }

  // downloaded once, then read from disk so that the game also starts without a network
  string Cached(string url, string file) {
    var path = System.IO.Path.Combine(root, "cache", file);
    if (!File.Exists(path)) Ensure(url, path, null);
    return File.ReadAllText(path, Encoding.UTF8);
  }

  void All(string title, List<Item> items, bool verifyExisting) {
    int done = 0;
    progress(title, 0);
    try {
      Parallel.ForEach(items, new ParallelOptions { MaxDegreeOfParallelism = 8 }, (it, state) => {
        if (Cancel) { state.Stop(); return; }
        Ensure(it.Url, it.Path, it.Sha1, verifyExisting);
        int n = Interlocked.Increment(ref done);
        if (n % 5 == 0 || n == items.Count) progress(title, (float)n / items.Count);
      });
    } catch (AggregateException e) { throw e.Flatten().InnerExceptions[0]; }
    if (Cancel) throw new OperationCanceledException();
  }

  static bool RulesOk(object o) {
    var rules = Arr(o, "rules");
    if (rules.Length == 0) return true;
    bool ok = false;
    foreach (var r in rules) {
      bool applies = true;
      var os = Map(r, "os");
      if (os != null && S(os, "name") != null && S(os, "name") != "windows") applies = false;
      if (os != null && S(os, "arch") == "x86") applies = false;
      if (Map(r, "features") != null) applies = false;
      if (applies) ok = S(r, "action") == "allow";
    }
    return ok;
  }

  static string MavenPath(string name) {
    var p = name.Split(':');
    return p[0].Replace('.', '/') + "/" + p[1] + "/" + p[2] + "/" + p[1] + "-" + p[2] + (p.Length > 3 ? "-" + p[3] : "") + ".jar";
  }

  // ---- install ----
  public ProcessStartInfo Prepare() {
    var pack = (Dictionary<string, object>)Parse(File.ReadAllText(System.IO.Path.Combine(game, "pack.json"), Encoding.UTF8));
    string mc = S(pack, "mc"), loader = S(pack, "loader");

    progress("Список версий", 0);
    var entry = Arr(Parse(Cached(Manifest, "versions-" + mc + ".json")), "versions").FirstOrDefault(v => S(v, "id") == mc);
    if (entry == null) throw new Exception("нет версии " + mc + " у Mojang");
    var jsonPath = System.IO.Path.Combine(root, "versions", mc, mc + ".json");
    Ensure(S(entry, "url"), jsonPath, S(entry, "sha1"));
    var version = Parse(File.ReadAllText(jsonPath, Encoding.UTF8));

    progress("Клиент Minecraft", 0);
    var client = Map(Map(version, "downloads"), "client");
    var jar = System.IO.Path.Combine(root, "versions", mc, mc + ".jar");
    Ensure(S(client, "url"), jar, S(client, "sha1"));

    var fabric = Parse(Cached(FabricMeta + mc + "/" + loader + "/profile/json", "fabric-" + mc + "-" + loader + ".json"));
    var libs = new List<Item>(); var natives = new List<string>(); var seen = new HashSet<string>();
    Func<string, string> lib = rel => System.IO.Path.Combine(root, "libraries", rel.Replace('/', '\\'));
    // fabric first: its versions of shared libraries win
    foreach (var l in Arr(fabric, "libraries")) {
      var name = S(l, "name"); var url = (S(l, "url") ?? "https://maven.fabricmc.net/").TrimEnd('/') + "/";
      var rel = MavenPath(name);
      if (seen.Add(Key(name))) libs.Add(new Item { Url = url + rel, Path = lib(rel), Sha1 = S(l, "sha1") });
    }
    foreach (var l in Arr(version, "libraries")) {
      if (!RulesOk(l)) continue;
      var name = S(l, "name"); var art = Map(Map(l, "downloads"), "artifact");
      if (art == null) continue;
      bool isNative = name.Contains(":natives-");
      if (isNative && !name.EndsWith(":natives-windows")) continue;
      if (!seen.Add(Key(name))) continue;
      var item = new Item { Url = S(art, "url"), Path = lib(S(art, "path")), Sha1 = S(art, "sha1") };
      libs.Add(item);
      if (isNative) natives.Add(item.Path);
    }
    All("Библиотеки", libs, true);

    var nativeDir = System.IO.Path.Combine(root, "versions", mc, "natives");
    Directory.CreateDirectory(System.IO.Path.Combine(nativeDir, "java"));
    foreach (var n in natives)
      using (var z = ZipFile.OpenRead(n))
        foreach (var e in z.Entries.Where(e => e.Name.EndsWith(".dll")))
          foreach (var dir in new[] { nativeDir, System.IO.Path.Combine(nativeDir, "java") })
            try { e.ExtractToFile(System.IO.Path.Combine(dir, e.Name), true); } catch (IOException) { }  // in use by a running game

    var index = Map(version, "assetIndex");
    var indexPath = System.IO.Path.Combine(root, "assets", "indexes", S(index, "id") + ".json");
    Ensure(S(index, "url"), indexPath, S(index, "sha1"));
    var assets = new List<Item>(); var hashes = new HashSet<string>();
    foreach (var o in Map(Parse(File.ReadAllText(indexPath, Encoding.UTF8)), "objects").Values) {
      var h = S(o, "hash");
      if (hashes.Add(h)) assets.Add(new Item { Url = Assets + h.Substring(0, 2) + "/" + h, Path = System.IO.Path.Combine(root, "assets", "objects", h.Substring(0, 2), h), Sha1 = h });
    }
    All("Ресурсы игры", assets, false);

    string logging = null;
    var log = Map(Map(version, "logging"), "client");
    if (log != null) {
      var f = Map(log, "file");
      var path = System.IO.Path.Combine(root, "assets", "log_configs", S(f, "id"));
      Ensure(S(f, "url"), path, S(f, "sha1"));
      logging = S(log, "argument").Replace("${path}", path);
    }

    var java = InstallJava(S(Map(version, "javaVersion"), "component") ?? "java-runtime-delta");
    All("Моды", Arr(pack, "mods").Select(m => new Item { Url = S(m, "url"), Path = System.IO.Path.Combine(game, "mods", S(m, "file")), Sha1 = S(m, "sha1") }).ToList(), true);
    All("Р РµСЃСѓСЂСЃРїР°Рє", Arr(pack, "resourcepacks").Select(m => new Item { Url = S(m, "url"), Path = System.IO.Path.Combine(game, "resourcepacks", S(m, "file")), Sha1 = S(m, "sha1") }).ToList(), true);
    Options(pack);
    EnablePacks(Arr(pack, "enable").Select(Convert.ToString).ToList());

    // ---- command line ----
    var classpath = string.Join(";", libs.Select(x => x.Path).Concat(new[] { jar }));
    const string player = "Player";
    var vars = new Dictionary<string, string> {
      { "natives_directory", nativeDir }, { "launcher_name", "InfinityDungeon" }, { "launcher_version", "1.0" },
      { "classpath", classpath }, { "classpath_separator", ";" }, { "library_directory", System.IO.Path.Combine(root, "libraries") },
      { "auth_player_name", player }, { "version_name", mc }, { "game_directory", game }, { "assets_root", System.IO.Path.Combine(root, "assets") },
      { "assets_index_name", S(index, "id") }, { "auth_uuid", OfflineId(player) }, { "auth_access_token", "0" }, { "clientid", "0" },
      { "auth_xuid", "0" }, { "user_type", "legacy" }, { "version_type", "release" }, { "user_properties", "{}" }
    };
    var args = new List<string> { "-Xmx4G", "-Xms1G" };
    args.AddRange(Arr(pack, "jvm").Select(Convert.ToString));
    Add(args, Arr(Map(version, "arguments"), "jvm"), vars);
    Add(args, Arr(Map(fabric, "arguments"), "jvm"), vars);
    if (logging != null) args.Add(logging);
    args.Add(S(fabric, "mainClass"));
    Add(args, Arr(Map(version, "arguments"), "game"), vars);
    Add(args, Arr(Map(fabric, "arguments"), "game"), vars);

    return new ProcessStartInfo(java, string.Join(" ", args.Select(Quote))) { WorkingDirectory = game, UseShellExecute = false };
  }

  // group:artifact(:classifier) without the version
  static string Key(string name) { var p = name.Split(':'); return p[0] + ":" + p[1] + (p.Length > 3 ? ":" + p[3] : ""); }

  string InstallJava(string component) {
    var dir = System.IO.Path.Combine(root, "runtime", component);
    var exe = System.IO.Path.Combine(dir, "bin", "javaw.exe");
    var ok = System.IO.Path.Combine(dir, ".ok");
    if (File.Exists(ok) && File.Exists(exe)) return exe;
    progress("Java для игры", 0);
    var list = Arr(Map(Parse(Cached(JavaAll, "java-all.json")), "windows-x64"), component);
    if (list.Length == 0) throw new Exception("Mojang не даёт Java " + component);
    var files = Map(Parse(Cached(S(Map(list[0], "manifest"), "url"), "java-" + component + ".json")), "files");
    var items = new List<Item>();
    foreach (var f in files) {
      var path = System.IO.Path.Combine(dir, f.Key.Replace('/', '\\'));
      if (S(f.Value, "type") == "directory") Directory.CreateDirectory(path);
      else if (S(f.Value, "type") == "file") {
        var raw = Map(Map(f.Value, "downloads"), "raw");
        items.Add(new Item { Url = S(raw, "url"), Path = path, Sha1 = S(raw, "sha1") });
      }
    }
    All("Java для игры", items, true);
    File.WriteAllText(ok, "ok");
    return exe;
  }

  // first start only: language and no first-run questions
  void Options(Dictionary<string, object> pack) {
    var file = System.IO.Path.Combine(game, "options.txt");
    if (!File.Exists(file)) File.WriteAllLines(file, Arr(pack, "options").Select(Convert.ToString).ToArray());
  }

  // switches the packs on once; if the player turns one off later, it stays off
  void EnablePacks(List<string> packs) {
    var mark = System.IO.Path.Combine(game, "packs-enabled.txt");
    var done = File.Exists(mark) ? File.ReadAllLines(mark).ToList() : new List<string>();
    var fresh = packs.Where(p => !done.Contains(p)).ToList();
    if (fresh.Count == 0) return;
    var file = System.IO.Path.Combine(game, "options.txt");
    var lines = File.ReadAllLines(file).ToList();
    int i = lines.FindIndex(l => l.StartsWith("resourcePacks:"));
    var on = i < 0 ? new List<string>() : ((object[])Parse(lines[i].Substring("resourcePacks:".Length))).Select(Convert.ToString).ToList();
    if (!on.Contains("vanilla")) on.Insert(0, "vanilla");
    on.AddRange(fresh.Where(p => !on.Contains(p)));
    var line = "resourcePacks:" + new JavaScriptSerializer().Serialize(on);
    if (i < 0) lines.Add(line); else lines[i] = line;
    File.WriteAllLines(file, lines.ToArray());
    File.WriteAllLines(mark, done.Concat(fresh).ToArray());
  }

  static string OfflineId(string name) {
    using (var md5 = MD5.Create()) {
      var h = md5.ComputeHash(Encoding.UTF8.GetBytes("OfflinePlayer:" + name));
      h[6] = (byte)((h[6] & 0x0f) | 0x30); h[8] = (byte)((h[8] & 0x3f) | 0x80);
      return BitConverter.ToString(h).Replace("-", "").ToLowerInvariant();
    }
  }

  static void Add(List<string> to, object[] args, Dictionary<string, string> vars) {
    Func<string, string> sub = s => { foreach (var v in vars) s = s.Replace("${" + v.Key + "}", v.Value); return s; };
    foreach (var a in args) {
      if (a is string) { to.Add(sub((string)a)); continue; }
      if (!RulesOk(a)) continue;
      var d = (Dictionary<string, object>)a; var value = d["value"];
      if (value is string) to.Add(sub((string)value));
      else foreach (var x in (object[])value) to.Add(sub(Convert.ToString(x)));
    }
  }

  // Windows command line quoting
  static string Quote(string a) {
    if (a.Length > 0 && a.IndexOfAny(new[] { ' ', '\t', '"' }) < 0) return a;
    var b = new StringBuilder("\""); int slashes = 0;
    foreach (var c in a) {
      if (c == '\\') { slashes++; continue; }
      if (c == '"') b.Append('\\', slashes * 2 + 1); else b.Append('\\', slashes);
      slashes = 0; b.Append(c);
    }
    return b.Append('\\', slashes * 2).Append('"').ToString();
  }
}
