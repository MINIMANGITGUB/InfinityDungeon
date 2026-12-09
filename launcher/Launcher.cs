// PixelLauncher: installs and updates a game from GitHub Releases, shows the changelog, starts the game,
// opens its folder and deletes its files. Pixel-perfect window drawn from LauncherUI sprites and PicoFont.
// Infinity Dungeon copy: the release holds game/pack.json and the mod, Minecraft.cs downloads the rest. C# 5.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;

// ---------------- embedded data ----------------
static class Res {
  public static byte[] Bytes(string name) {
    using (var s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name)) {
      if (s == null) throw new Exception("Missing resource " + name);
      var m = new MemoryStream(); s.CopyTo(m); return m.ToArray();
    }
  }
  public static Dictionary<string, object> Json(string name) {
    var text = Encoding.UTF8.GetString(Bytes(name)).TrimStart('\uFEFF');
    return (Dictionary<string, object>)new JavaScriptSerializer().DeserializeObject(text);
  }
}

static class J {
  public static Dictionary<string, object> Obj(Dictionary<string, object> d, string k) { return (Dictionary<string, object>)d[k]; }
  public static string Str(Dictionary<string, object> d, string k, string def = "") { object v; return d.TryGetValue(k, out v) && v != null ? Convert.ToString(v) : def; }
  public static int Int(Dictionary<string, object> d, string k, int def = 0) { object v; return d.TryGetValue(k, out v) && v != null ? Convert.ToInt32(v) : def; }
  public static string[] List(Dictionary<string, object> d, string k) {
    object v; if (!d.TryGetValue(k, out v) || !(v is object[])) return new string[0];
    return ((object[])v).Select(Convert.ToString).ToArray();
  }
}

class Config {
  public string Title, Repo, Asset, Exe, DataFolder, SaveDir;
  public string[] KeepFiles;
  public int Width, Height;
  public static Config Load() {
    var d = Res.Json("config.json");
    var c = new Config {
      Title = J.Str(d, "title"), Repo = J.Str(d, "repo"), Asset = J.Str(d, "asset"), Exe = J.Str(d, "exe"),
      DataFolder = J.Str(d, "dataFolder"), SaveDir = Expand(J.Str(d, "saveDir")), KeepFiles = J.List(d, "keepFiles"),
      Width = J.Int(d, "windowWidth", 240), Height = J.Int(d, "windowHeight", 150)
    };
    if (c.DataFolder.Length == 0 || c.DataFolder.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0 || c.DataFolder.Trim('.', ' ').Length == 0)
      throw new Exception("config: dataFolder must be a plain folder name");
    return c;
  }
  public static string Expand(string p) {
    if (string.IsNullOrEmpty(p)) return "";
    p = p.Replace("%DESKTOP%", Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory));
    return Environment.ExpandEnvironmentVariables(p).Replace('/', '\\');
  }
}

// ---------------- pixels ----------------
class Pix {
  public readonly int W, H;
  public readonly int[] D;
  public Pix(int w, int h) { W = w; H = h; D = new int[w * h]; }
  public static Pix Load(string resource) {
    using (var bmp = new Bitmap(new MemoryStream(Res.Bytes(resource)))) {
      var p = new Pix(bmp.Width, bmp.Height);
      for (int y = 0; y < p.H; y++) for (int x = 0; x < p.W; x++) p.D[y * p.W + x] = bmp.GetPixel(x, y).ToArgb();
      return p;
    }
  }
  public int Get(int x, int y) { return D[y * W + x]; }
  public void Set(int x, int y, int c) { if (x >= 0 && y >= 0 && x < W && y < H && (c >> 24) != 0) D[y * W + x] = c; }
  public void Fill(int x, int y, int w, int h, int c) { for (int j = y; j < y + h; j++) for (int i = x; i < x + w; i++) Set(i, j, c); }
  public void Lighten(Rectangle r, int add) {
    for (int y = Math.Max(0, r.Top); y < Math.Min(H, r.Bottom); y++)
      for (int x = Math.Max(0, r.Left); x < Math.Min(W, r.Right); x++) {
        int c = D[y * W + x];
        int cr = Math.Min(255, ((c >> 16) & 255) + add), cg = Math.Min(255, ((c >> 8) & 255) + add), cb = Math.Min(255, (c & 255) + add);
        D[y * W + x] = (c & unchecked((int)0xFF000000)) | (cr << 16) | (cg << 8) | cb;
      }
  }
}

class PixelFont {
  Pix atlas; Dictionary<string, object> map; int cell, spacing, space;
  public PixelFont(string style) {
    var d = Res.Json("pico.json");
    atlas = Pix.Load("pico.png");
    map = J.Obj(J.Obj(d, "styles"), style);
    cell = J.Int(d, "cellHeight"); spacing = J.Int(d, "spacing"); space = J.Int(d, "spaceAdvance");
  }
  int[] Glyph(char c) {
    object v; if (!map.TryGetValue(((int)c).ToString(), out v)) v = map["63"];
    return ((object[])v).Select(Convert.ToInt32).ToArray();
  }
  int Advance(char c) { return c == ' ' ? space : Glyph(c)[2] + spacing; }
  public int Measure(string s) { return s.Sum(c => Advance(c)) - (s.Length > 0 ? spacing : 0); }
  // y = top row of capital letters. shadow = 0 for none
  public void Draw(Pix to, string s, int x, int y, int color, int shadow = 0, int maxX = int.MaxValue) {
    foreach (char c in s) {
      if (c != ' ') {
        var g = Glyph(c);
        if (x + g[2] > maxX) break;
        for (int j = 0; j < cell; j++) for (int i = 0; i < g[2]; i++) {
          if ((atlas.Get(g[0] + i, g[1] + j) >> 24) != 0) to.Set(x + i, y - 2 + j, color);
          else if (shadow != 0 && j > 0 && (atlas.Get(g[0] + i, g[1] + j - 1) >> 24) != 0) to.Set(x + i, y - 2 + j, shadow);
        }
      }
      x += Advance(c);
    }
  }
  public List<string> Wrap(string text, int width) {
    var res = new List<string>(); var line = "";
    foreach (var word in text.Split(' ')) {
      var test = line.Length == 0 ? word : line + " " + word;
      if (Measure(test) <= width) { line = test; continue; }
      if (line.Length > 0) res.Add(line);
      line = word;
      while (Measure(line) > width && line.Length > 1) {
        int n = line.Length - 1; while (n > 1 && Measure(line.Substring(0, n)) > width) n--;
        res.Add(line.Substring(0, n)); line = line.Substring(n);
      }
    }
    res.Add(line);
    return res;
  }
}

class Skin {
  Dictionary<string, object> layout;
  Dictionary<string, Pix> sprites = new Dictionary<string, Pix>();
  public PixelFont Font;
  public Skin() { layout = Res.Json("layout.json"); Font = new PixelFont(J.Str(J.Obj(layout, "text"), "style", "thin")); }
  public Pix Sprite(string name) { Pix p; if (!sprites.TryGetValue(name, out p)) sprites[name] = p = Pix.Load("sprite." + name + ".png"); return p; }
  public Dictionary<string, object> Section(string name) { return J.Obj(layout, name); }
  public Dictionary<string, object> Element(string id) {
    return ((object[])layout["elements"]).Cast<Dictionary<string, object>>().First(e => J.Str(e, "id") == id);
  }
  public static Rectangle Resolve(Dictionary<string, object> e, int W, int H) {
    int x, y, w, h;
    if (e.ContainsKey("w")) { w = J.Int(e, "w"); x = e.ContainsKey("l") ? J.Int(e, "l") : W - J.Int(e, "r") - w; }
    else { x = J.Int(e, "l"); w = W - x - J.Int(e, "r"); }
    if (e.ContainsKey("h")) { h = J.Int(e, "h"); y = e.ContainsKey("t") ? J.Int(e, "t") : H - J.Int(e, "b") - h; }
    else { y = J.Int(e, "t"); h = H - y - J.Int(e, "b"); }
    return new Rectangle(x, y, w, h);
  }
  public static int Color(string hex) { return unchecked((int)0xFF000000) | Convert.ToInt32(hex.TrimStart('#'), 16); }
  public void Nine(Pix to, string name, Rectangle r) {
    var s = Sprite(name);
    for (int j = 0; j < r.Height; j++) {
      int sy = j == 0 ? 0 : j == r.Height - 1 ? 2 : 1;
      for (int i = 0; i < r.Width; i++) {
        int sx = i == 0 ? 0 : i == r.Width - 1 ? 2 : 1;
        to.Set(r.X + i, r.Y + j, s.Get(sx, sy));
      }
    }
  }
  public void Icon(Pix to, string name, Rectangle r, int push) {
    var s = Sprite(name);
    int x = r.X + (int)Math.Floor((r.Width - s.W) / 2.0), y = r.Y + (int)Math.Ceiling((r.Height - s.H) / 2.0) + push;
    for (int j = 0; j < s.H; j++) for (int i = 0; i < s.W; i++) to.Set(x + i, y + j, s.Get(i, j));
  }
}

// ---------------- releases ----------------
class Release {
  public string Tag, Name, Body, Date, Url;
  public long Size;
}

static class Versions {
  static int[] Nums(string v) {
    return (v ?? "").TrimStart('v', 'V').Split('.').Select(x => { int n; return int.TryParse(new string(x.TakeWhile(char.IsDigit).ToArray()), out n) ? n : 0; }).ToArray();
  }
  public static bool Newer(string a, string b) {  // is a newer than b
    var x = Nums(a); var y = Nums(b);
    for (int i = 0; i < Math.Max(x.Length, y.Length); i++) {
      int p = i < x.Length ? x[i] : 0, q = i < y.Length ? y[i] : 0;
      if (p != q) return p > q;
    }
    return false;
  }
  public static List<Release> Parse(string json, string asset) {
    var res = new List<Release>();
    var list = new JavaScriptSerializer { MaxJsonLength = int.MaxValue }.DeserializeObject(json) as object[];
    foreach (var d in (list ?? new object[0]).OfType<Dictionary<string, object>>()) {
      if (J.Str(d, "draft") == "True" || J.Str(d, "prerelease") == "True") continue;
      var r = new Release { Tag = J.Str(d, "tag_name"), Name = J.Str(d, "name"), Body = J.Str(d, "body"), Date = J.Str(d, "published_at") };
      object assets; d.TryGetValue("assets", out assets);
      foreach (var a in ((assets as object[]) ?? new object[0]).OfType<Dictionary<string, object>>()) {
        if (!string.Equals(J.Str(a, "name"), asset, StringComparison.OrdinalIgnoreCase)) continue;
        r.Url = J.Str(a, "browser_download_url");
        long.TryParse(J.Str(a, "size"), out r.Size);
      }
      res.Add(r);
    }
    res.Sort((p, q) => Newer(p.Tag, q.Tag) ? -1 : Newer(q.Tag, p.Tag) ? 1 : 0);
    return res;
  }
}

// ---------------- files ----------------
class Store {
  readonly Config cfg;
  public readonly string Root;
  public Store(Config c, string root) { cfg = c; Root = root; }
  public string GameDir { get { return Path.Combine(Root, "game"); } }
  public string DownloadDir { get { return Path.Combine(Root, "download"); } }
  public string GameExe { get { return Path.Combine(GameDir, cfg.Exe); } }
  public string Changelog { get { return Path.Combine(Root, "changelog.json"); } }
  public bool Installed { get { return File.Exists(GameExe); } }
  public string Version {
    get { try { var f = Path.Combine(GameDir, "version.txt"); return File.Exists(f) ? File.ReadAllText(f).Trim() : ""; } catch { return ""; } }
  }
  // unpack over the old files; keepFiles that already exist are left alone
  public void Install(string zip, string tag) {
    Directory.CreateDirectory(GameDir);
    var mods = Path.Combine(GameDir, "mods");
    if (Directory.Exists(mods)) Directory.Delete(mods, true);  // old mod versions must not stay
    var mark = Path.Combine(GameDir, "version.txt");
    var full = Path.GetFullPath(GameDir).TrimEnd('\\') + "\\";
    using (var z = ZipFile.OpenRead(zip)) {
      File.Delete(mark);  // an interrupted unpack is offered as an update again
      foreach (var e in z.Entries) {
        if (e.FullName.EndsWith("/") || e.FullName.EndsWith("\\")) continue;
        string dest = Path.GetFullPath(Path.Combine(GameDir, e.FullName));
        if (!dest.StartsWith(full, StringComparison.OrdinalIgnoreCase)) continue;  // zip entry pointing outside
        if (cfg.KeepFiles.Contains(Path.GetFileName(dest), StringComparer.OrdinalIgnoreCase) && File.Exists(dest)) continue;
        Directory.CreateDirectory(Path.GetDirectoryName(dest));
        e.ExtractToFile(dest, true);
      }
    }
    File.WriteAllText(mark, tag);
    File.Delete(zip);
  }
  // never delete a drive, a user folder or anything that contains one
  public static bool SafeToDelete(string dir) {
    if (string.IsNullOrEmpty(dir) || !Path.IsPathRooted(dir) || dir.Contains("%")) return false;
    var full = Path.GetFullPath(dir).TrimEnd('\\') + "\\";
    if (full.Length <= Path.GetPathRoot(full).Length) return false;
    var guard = new[] {
      Environment.SpecialFolder.UserProfile, Environment.SpecialFolder.ApplicationData, Environment.SpecialFolder.LocalApplicationData,
      Environment.SpecialFolder.MyDocuments, Environment.SpecialFolder.DesktopDirectory, Environment.SpecialFolder.Windows,
      Environment.SpecialFolder.ProgramFiles
    };
    return !guard.Select(f => Environment.GetFolderPath(f)).Where(p => p.Length > 0)
      .Any(p => (p.TrimEnd('\\') + "\\").StartsWith(full, StringComparison.OrdinalIgnoreCase));
  }
  public List<string> Delete(bool saves) {
    // saves and settings live in game/, so "delete game" removes only what can be downloaded again
    var dirs = new List<string> { Path.Combine(Root, "mc"), Path.Combine(GameDir, "mods"), DownloadDir };
    try { File.Delete(GameExe); File.Delete(Path.Combine(GameDir, "version.txt")); } catch (Exception e) { dirs.Clear(); return new List<string> { e.Message }; }
    var errs = new List<string>();
    if (saves && cfg.SaveDir.Length > 0) { if (SafeToDelete(cfg.SaveDir)) dirs.Add(cfg.SaveDir); else errs.Add(cfg.SaveDir); }
    foreach (var d in dirs)
      try { if (Directory.Exists(d)) Directory.Delete(d, true); } catch (Exception e) { errs.Add(d + ": " + e.Message); }
    return errs;
  }
}

// ---------------- window ----------------
class LauncherForm : Form {
  readonly Config cfg; readonly Skin skin; readonly Store store;
  readonly string releasesUrl;
  List<Release> releases = new List<Release>();
  Release latest;
  bool busy, asking, maximized;
  float progress;
  string status = "";  // problem or short note, shown in the bottom line
  int scale = 1, gw, gh, scroll;
  string hover = "", pressed = "";
  bool dragThumb; int dragOffset;
  Point restore;
  WebClient download;
  Minecraft minecraft;
  string stage = "";

  public LauncherForm(Config c, string root, string url) {
    cfg = c; skin = new Skin(); store = new Store(c, root); releasesUrl = url;
    gw = cfg.Width; gh = cfg.Height;
    Text = cfg.Title;
    FormBorderStyle = FormBorderStyle.None;
    StartPosition = FormStartPosition.Manual;
    KeyPreview = true;
    try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }
    var screen = Screen.FromPoint(Cursor.Position);
    scale = ScaleFor(screen.Bounds.Size);
    var size = CanvasSize();
    ClientSize = new Size(size.Width * scale, size.Height * scale);
    var area = screen.WorkingArea;
    Location = new Point(area.X + (area.Width - ClientSize.Width) / 2, area.Y + (area.Height - ClientSize.Height) / 2);
    LoadCached();
    Shown += (a, b) => { Redraw(); new Thread(Fetch) { IsBackground = true }.Start(); };
  }

  int ScaleFor(Size screen) {
    var s = skin.Section("screen");
    return Math.Max(1, Math.Min(screen.Width / J.Int(s, "baseWidth", 384), screen.Height / J.Int(s, "baseHeight", 216)));
  }
  Size CanvasSize() {
    var s = skin.Section("shadow");
    return new Size(gw + J.Int(s, "dx") + J.Int(s, "grow"), gh + J.Int(s, "dy") + J.Int(s, "grow"));
  }

  // ---- releases ----
  void LoadCached() {
    try { if (File.Exists(store.Changelog)) releases = Versions.Parse(File.ReadAllText(store.Changelog, Encoding.UTF8), cfg.Asset); } catch { }
  }
  public static string DownloadText(string url) {
    ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072;  // TLS 1.2
    using (var wc = new WebClient()) {
      wc.Encoding = Encoding.UTF8;
      wc.Headers.Add("User-Agent", "PixelLauncher");
      wc.Headers.Add("Accept", "application/vnd.github+json");
      return wc.DownloadString(url);
    }
  }
  void Fetch() {
    try {
      var json = DownloadText(releasesUrl);
      var list = Versions.Parse(json, cfg.Asset);
      Post(() => {
        releases = list;
        latest = list.FirstOrDefault(r => r.Url != null);
        try { Directory.CreateDirectory(store.Root); File.WriteAllText(store.Changelog, json, Encoding.UTF8); } catch { }
        Idle();
      });
    } catch (Exception e) {
      Post(() => { status = "Нет связи с GitHub"; Debug.WriteLine(e); Redraw(); });
    }
  }
  void Post(Action a) { try { if (!IsDisposed) BeginInvoke(a); } catch (InvalidOperationException) { } }

  static string Ver(string tag) { return string.IsNullOrEmpty(tag) ? "?" : tag.TrimStart('v', 'V'); }
  bool UpdateAvailable { get { return latest != null && (!store.Installed || Versions.Newer(latest.Tag, store.Version)); } }
  bool CanPlay { get { return !busy && (store.Installed || latest != null); } }

  // state when nothing is running
  void Idle() {
    progress = store.Installed && !UpdateAvailable ? 1 : 0;
    status = "";
    Redraw();
  }
  // installed version, "old > new" when there is an update, or the version that will be installed
  string VersionLabel {
    get {
      if (!store.Installed) return latest != null ? "v" + Ver(latest.Tag) : "";
      return "v" + Ver(store.Version) + (UpdateAvailable ? " > " + Ver(latest.Tag) : "");
    }
  }

  // ---- actions ----
  void OnPlay() {
    if (!CanPlay) return;
    if (!UpdateAvailable) { Launch(); return; }
    Install(latest);
  }
  // downloads whatever is missing (Minecraft, Java, Fabric, mods), then starts the game or just finishes the install
  void Launch(bool start = true) {
    busy = true; progress = 0; status = ""; stage = "РџСЂРѕРІРµСЂРєР°"; Redraw();
    minecraft = new Minecraft(store.Root, (name, p) => Post(() => { if (!busy) return; stage = name; progress = p; Redraw(); }));
    new Thread(() => {
      try {
        var game = minecraft.Prepare();
        Post(() => {
          busy = false;
          if (!start) { Idle(); return; }
          try { Process.Start(game); Close(); }
          catch (Exception e) { Fail("РќРµ СѓРґР°Р»РѕСЃСЊ Р·Р°РїСѓСЃС‚РёС‚СЊ: " + e.Message); }
        });
      } catch (OperationCanceledException) { }
      catch (Exception e) { Post(() => Fail("РћС€РёР±РєР°: " + e.Message)); }
    }) { IsBackground = true }.Start();
  }

  void Install(Release r) {
    busy = true; progress = 0; status = ""; stage = "РњРѕРґ"; Redraw();
    string zip = Path.Combine(store.DownloadDir, cfg.Asset);
    try { Directory.CreateDirectory(store.DownloadDir); }
    catch (Exception e) { Fail("Нет доступа к папке: " + e.Message); return; }
    download = new WebClient();
    download.Headers.Add("User-Agent", "PixelLauncher");
    download.DownloadProgressChanged += (a, e) => Post(() => {
      if (!busy) return;
      long all = e.TotalBytesToReceive > 0 ? e.TotalBytesToReceive : r.Size;
      progress = all > 0 ? Math.Min(1f, (float)e.BytesReceived / all) : 0;
      Redraw();
    });
    download.DownloadFileCompleted += (a, e) => Post(() => {
      download.Dispose(); download = null;
      if (e.Error != null) { Fail("Ошибка скачивания: " + e.Error.Message); return; }
      progress = 1; Redraw();
      new Thread(() => {
        string err = null;
        try {
          if (r.Size > 0 && new FileInfo(zip).Length != r.Size) throw new Exception("файл скачался не полностью");
          store.Install(zip, r.Tag);
        } catch (Exception x) { err = x.Message; }
        Post(() => {
          if (err != null) { Fail("Не распаковалось (игра запущена?): " + err); return; }
          busy = false; Launch(false);
        });
      }) { IsBackground = true }.Start();
    });
    ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072;
    download.DownloadFileAsync(new Uri(r.Url), zip);
  }
  void Fail(string message) { busy = false; progress = 0; status = message; scroll = 0; Redraw(); }
  void OpenFolder() {
    try {
      var dir = store.Installed ? store.GameDir : store.Root;
      Directory.CreateDirectory(dir);
      Process.Start("explorer.exe", "\"" + dir + "\"");
    } catch (Exception e) { status = e.Message; Redraw(); }
  }
  void Delete(bool saves) {
    asking = false;
    var errs = store.Delete(saves);
    Idle();
    if (errs.Count > 0) status = "Не всё удалилось: игра запущена?";
    Redraw();
  }
  void ToggleMaximize() {
    var screen = Screen.FromHandle(Handle);
    maximized = !maximized;
    if (maximized) {
      restore = Location;
      var extra = new Size(CanvasSize().Width - gw, CanvasSize().Height - gh);
      gw = screen.WorkingArea.Width / scale - extra.Width; gh = screen.WorkingArea.Height / scale - extra.Height;
      Location = screen.WorkingArea.Location;
    } else { gw = cfg.Width; gh = cfg.Height; Location = restore; }
    scroll = 0;
    var s = CanvasSize();
    ClientSize = new Size(s.Width * scale, s.Height * scale);
    Redraw();
  }

  // ---- layout ----
  Rectangle El(string id) { return Skin.Resolve(skin.Element(id), gw, gh); }
  Rectangle Panel { get { return El("panel"); } }
  int TextLeft { get { return J.Int(J.Obj(skin.Section("text"), "console"), "l"); } }
  int TextTop { get { return J.Int(J.Obj(skin.Section("text"), "console"), "t"); } }
  int Step { get { return J.Int(J.Obj(skin.Section("text"), "console"), "lineStep", 7); } }
  int TextWidth { get { return gw - J.Int(skin.Section("scroll"), "r") - 4 - TextLeft; } }

  class Line { public string Text; public int Color; }
  List<Line> LogLines() {
    var res = new List<Line>();
    int body = Skin.Color(J.Str(J.Obj(skin.Section("text"), "console"), "color"));
    Action<string, int> add = (s, c) => res.AddRange(skin.Font.Wrap(s, TextWidth).Select(x => new Line { Text = x, Color = c }));
    foreach (var r in releases) {
      add("Версия " + Ver(r.Tag), Skin.Color(J.Str(J.Obj(skin.Section("text"), "console"), "versionColor", "#83769C")));
      foreach (var raw in r.Body.Replace("\r", "").Split('\n')) {
        var l = raw.Trim().TrimStart('#').Replace("**", "").Replace("`", "").Trim();
        if (l.Length == 0) continue;
        if (l.StartsWith("* ")) l = "- " + l.Substring(2);
        add(l, body);
      }
    }
    return res;
  }
  int LogTop { get { return TextTop; } }
  int VisibleLines { get { return Math.Max(1, (Panel.Bottom - 1 - LogTop) / Step); } }
  int MaxScroll { get { return Math.Max(0, LogLines().Count - VisibleLines); } }

  Rectangle TrackRect {
    get { var s = skin.Section("scroll"); return new Rectangle(gw - J.Int(s, "r") - 1, J.Int(s, "t"), 1, gh - J.Int(s, "t") - J.Int(s, "b")); }
  }
  Rectangle ThumbRect {
    get {
      var t = TrackRect; int max = MaxScroll, total = max + VisibleLines;
      // thumb length = visible share of the text
      int h = Math.Min(t.Height, Math.Max(J.Int(skin.Section("scroll"), "minThumbHeight", 6), (int)Math.Round((double)t.Height * VisibleLines / total)));
      int y = t.Y + (max == 0 ? 0 : (int)Math.Round((t.Height - h) * (double)scroll / max));
      return new Rectangle(t.X - 1, y, 2, h);
    }
  }
  Dictionary<string, Rectangle> DialogButtons() {
    var p = Panel; var res = new Dictionary<string, Rectangle>();
    string[] ids = { "del-game", "del-all", "del-no" };
    int x = TextLeft, y = p.Bottom - 15;
    foreach (var id in ids) {
      if (id == "del-all" && cfg.SaveDir.Length == 0) continue;
      int w = skin.Font.Measure(DialogText(id)) + 8;
      res[id] = new Rectangle(x, y, w, 11); x += w + 3;
    }
    return res;
  }
  static string DialogText(string id) { return id == "del-game" ? "Игру" : id == "del-all" ? "Всё" : "Отмена"; }

  // ---- drawing ----
  public Pix Compose() {
    var size = CanvasSize();
    var pix = new Pix(size.Width, size.Height);
    var sh = skin.Section("shadow");
    int shadow = (J.Int(sh, "alpha") << 24) | (Skin.Color(J.Str(sh, "color")) & 0xFFFFFF);
    pix.Fill(J.Int(sh, "dx"), J.Int(sh, "dy"), gw + J.Int(sh, "grow"), gh + J.Int(sh, "grow"), shadow);
    skin.Nine(pix, J.Str(skin.Section("window"), "sprite"), new Rectangle(0, 0, gw, gh));
    var text = skin.Section("text"); var console = J.Obj(text, "console"); var percent = J.Obj(text, "percent");
    int white = Skin.Color(J.Str(console, "titleColor")), gray = Skin.Color(J.Str(console, "color"));

    skin.Font.Draw(pix, cfg.Title, 4, 3, white, Skin.Color(J.Str(percent, "shadow")), El("minimize").X - 3);

    foreach (var id in new[] { "panel", "minimize", "maximize", "close", "buttonB", "cancel", "play" }) {
      var e = skin.Element(id); var r = El(id);
      bool off = (id == "play" && !CanPlay) || ((id == "buttonB" || id == "cancel") && busy);
      skin.Nine(pix, id == "play" && off ? "button_gray" : J.Str(e, "sprite"), r);
      if (id == "panel") continue;
      bool over = hover == id && !off;
      if (over) pix.Lighten(r, pressed == id ? -20 : 28);
      skin.Icon(pix, J.Str(e, "icon"), r, over && pressed == id ? 1 : 0);
    }

    var p = Panel;
    if (asking) {
      int y = TextTop;
      foreach (var s in skin.Font.Wrap("Удалить файлы игры?", TextWidth)) { skin.Font.Draw(pix, s, TextLeft, y, white); y += Step; }
      y += 3;
      var note = cfg.SaveDir.Length > 0 ? "\"Игру\" - сохранения останутся. \"Всё\" - вместе с сохранениями." : "Лаунчер останется.";
      foreach (var s in skin.Font.Wrap(note, TextWidth)) { if (y + 5 > p.Bottom - 17) break; skin.Font.Draw(pix, s, TextLeft, y, gray); y += Step; }
      foreach (var b in DialogButtons()) {
        skin.Nine(pix, "button_gray", b.Value);
        if (hover == b.Key) pix.Lighten(b.Value, 28);
        skin.Font.Draw(pix, DialogText(b.Key), b.Value.X + 4, b.Value.Y + 3, white);
      }
    } else {
      var lines = LogLines(); scroll = Math.Max(0, Math.Min(scroll, MaxScroll));
      int y = LogTop;
      foreach (var l in lines.Skip(scroll).Take(VisibleLines)) { skin.Font.Draw(pix, l.Text, TextLeft, y, l.Color); y += Step; }
      if (MaxScroll > 0) {  // nothing to scroll: no scrollbar at all
      var track = TrackRect; var thumb = ThumbRect; var s = skin.Section("scroll");
      pix.Fill(track.X, track.Y, 1, track.Height, skin.Sprite(J.Str(s, "track")).Get(0, 0));
      var t = skin.Sprite(J.Str(s, "thumb")); int upper = (thumb.Height - 2) / 2;
      for (int j = 0; j < thumb.Height; j++) {
        int row = j == 0 ? 0 : j == thumb.Height - 1 ? 3 : j <= upper ? 1 : 2;
        pix.Set(thumb.X, thumb.Y + j, t.Get(0, row)); pix.Set(thumb.X + 1, thumb.Y + j, t.Get(1, row));
      }
      }
    }

    var pr = skin.Section("progress"); var bar = Skin.Resolve(pr, gw, gh);
    skin.Nine(pix, J.Str(pr, "back"), bar);
    int fw = (int)Math.Round(bar.Width * progress);
    if (fw > 0) skin.Nine(pix, J.Str(pr, "fill"), new Rectangle(bar.X, bar.Y, Math.Max(2, fw), bar.Height));
    var label = busy ? stage + " " + (int)Math.Round(progress * 100) + "%" : status.Length > 0 ? status : VersionLabel;
    string hint = hover == "buttonB" ? "Папка игры" : hover == "cancel" ? "Удалить" : hover == "play" && CanPlay ? (!UpdateAvailable ? "Играть" : store.Installed ? "Обновить" : "Установить") : "";
    skin.Font.Draw(pix, hint.Length > 0 ? hint : label, J.Int(percent, "l"), gh - J.Int(percent, "b"), Skin.Color(J.Str(percent, "color")), Skin.Color(J.Str(percent, "shadow")), El("buttonB").X - 2);
    return pix;
  }

  public static Bitmap Upscale(Pix p, int k) {
    var bmp = new Bitmap(p.W * k, p.H * k, PixelFormat.Format32bppPArgb);
    var data = bmp.LockBits(new Rectangle(0, 0, bmp.Width, bmp.Height), ImageLockMode.WriteOnly, PixelFormat.Format32bppPArgb);
    var row = new int[bmp.Width];
    for (int y = 0; y < p.H; y++) {
      for (int x = 0; x < p.W; x++) {
        int c = p.Get(x, y), a = (c >> 24) & 255;
        int pm = (a << 24) | ((((c >> 16) & 255) * a / 255) << 16) | ((((c >> 8) & 255) * a / 255) << 8) | ((c & 255) * a / 255);
        for (int i = 0; i < k; i++) row[x * k + i] = pm;
      }
      for (int j = 0; j < k; j++) Marshal.Copy(row, 0, new IntPtr(data.Scan0.ToInt64() + (long)(y * k + j) * data.Stride), row.Length);
    }
    bmp.UnlockBits(data);
    return bmp;
  }

  void Redraw() {
    if (!IsHandleCreated || IsDisposed) return;
    using (var bmp = Upscale(Compose(), scale)) Native.Show(Handle, bmp, Location);
  }

  // ---- input ----
  string HitTest(Point g) {
    foreach (var id in new[] { "minimize", "maximize", "close", "buttonB", "cancel", "play" }) if (El(id).Contains(g)) return id;
    if (asking) foreach (var b in DialogButtons()) if (b.Value.Contains(g)) return b.Key;
    return "";
  }
  Point Game(Point p) { return new Point(p.X / scale, p.Y / scale); }
  protected override void OnMouseDown(MouseEventArgs e) {
    if (e.Button != MouseButtons.Left) return;
    var g = Game(e.Location);
    pressed = HitTest(g);
    if (pressed == "" && !asking && MaxScroll > 0) {
      var t = ThumbRect; var tr = TrackRect;
      if (new Rectangle(t.X - 2, tr.Y, 6, tr.Height).Contains(g)) {
        dragThumb = true; dragOffset = t.Contains(t.X, g.Y) ? g.Y - t.Y : t.Height / 2; ScrollTo(g.Y); return;
      }
    }
    if (pressed == "" && g.Y < Panel.Y && g.X < gw && !maximized) { Native.Drag(Handle); return; }
    Redraw();
  }
  void ScrollTo(int y) {
    var tr = TrackRect; int free = tr.Height - ThumbRect.Height;
    scroll = free <= 0 ? 0 : (int)Math.Round((double)(y - dragOffset - tr.Y) / free * MaxScroll);
    Redraw();
  }
  protected override void OnMouseMove(MouseEventArgs e) {
    var g = Game(e.Location);
    if (dragThumb) { ScrollTo(g.Y); return; }
    var h = HitTest(g);
    if (h != hover) { hover = h; Cursor = h == "" ? Cursors.Default : Cursors.Hand; Redraw(); }
  }
  protected override void OnMouseLeave(EventArgs e) { if (hover != "") { hover = ""; Redraw(); } }
  protected override void OnMouseUp(MouseEventArgs e) {
    if (e.Button != MouseButtons.Left) return;
    dragThumb = false;
    var id = HitTest(Game(e.Location)); var was = pressed; pressed = "";
    if (id == "" || id != was) { Redraw(); return; }
    if (id == "close") Close();
    else if (id == "minimize") WindowState = FormWindowState.Minimized;
    else if (id == "maximize") ToggleMaximize();
    else if (id == "buttonB" && !busy) OpenFolder();
    else if (id == "cancel" && !busy) { asking = !asking; Redraw(); }
    else if (id == "play") { asking = false; Redraw(); OnPlay(); }
    else if (id == "del-game") Delete(false);
    else if (id == "del-all") Delete(true);
    else if (id == "del-no") { asking = false; Redraw(); }
  }
  protected override void OnMouseWheel(MouseEventArgs e) { scroll -= Math.Sign(e.Delta) * 3; Redraw(); }
  protected override void OnKeyDown(KeyEventArgs e) {
    if (e.KeyCode == Keys.Escape) { if (asking) { asking = false; Redraw(); } else Close(); }
    else if (e.KeyCode == Keys.Enter && !asking) OnPlay();
  }
  protected override void OnFormClosed(FormClosedEventArgs e) { if (download != null) download.CancelAsync(); if (minecraft != null) minecraft.Cancel = true; base.OnFormClosed(e); }

  protected override CreateParams CreateParams {
    get {
      var p = base.CreateParams;
      p.ExStyle |= 0x80000;  // WS_EX_LAYERED: per pixel alpha for the shadow
      p.Style |= 0x20000;    // WS_MINIMIZEBOX: minimize from the taskbar
      return p;
    }
  }

#if TEST
  // headless self test: fetch, install, delete and screenshots without showing a window
  public void SelfTest(string shots) {
    var json = DownloadText(releasesUrl);
    releases = Versions.Parse(json, cfg.Asset); latest = releases.FirstOrDefault(r => r.Url != null);
    Idle(); Shot(shots, "1_new");
    busy = true; progress = 0.5f; Shot(shots, "2_download"); busy = false;
    Directory.CreateDirectory(store.DownloadDir);
    var zip = Path.Combine(store.DownloadDir, cfg.Asset);
    using (var wc = new WebClient()) wc.DownloadFile(latest.Url, zip);
    store.Install(zip, latest.Tag); Idle(); Shot(shots, "3_installed");
    Console.WriteLine("installed=" + store.Installed + " version=" + store.Version + " update=" + UpdateAvailable);
    asking = true; Shot(shots, "4_delete"); asking = false;
    gw = 320; gh = 190; Shot(shots, "5_big"); gw = cfg.Width; gh = cfg.Height;
    var errs = store.Delete(false); Idle();
    Console.WriteLine("deleted errors=" + errs.Count + " installed=" + store.Installed);
    foreach (var bad in new[] { "", "C:\\", Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), Environment.GetFolderPath(Environment.SpecialFolder.UserProfile) })
      Console.WriteLine("safe(" + bad + ")=" + Store.SafeToDelete(bad));
  }
  // headless: install the release and everything for Minecraft, then start the game
  public void PlayTest() {
    var list = Versions.Parse(DownloadText(releasesUrl), cfg.Asset);
    var r = list.First(x => x.Url != null);
    Directory.CreateDirectory(store.DownloadDir);
    var zip = Path.Combine(store.DownloadDir, cfg.Asset);
    using (var wc = new WebClient()) wc.DownloadFile(r.Url, zip);
    store.Install(zip, r.Tag);
    var last = "";
    var game = new Minecraft(store.Root, (name, p) => { if (name != last) { last = name; Console.WriteLine(name); } }).Prepare();
    Console.WriteLine("start " + game.FileName);
    Process.Start(game);
  }
  void Shot(string dir, string name) { using (var b = Upscale(Compose(), 4)) b.Save(Path.Combine(dir, name + ".png"), ImageFormat.Png); }
#endif
}

static class Native {
  [StructLayout(LayoutKind.Sequential)] struct PT { public int X, Y; }
  [StructLayout(LayoutKind.Sequential)] struct SZ { public int W, H; }
  [StructLayout(LayoutKind.Sequential, Pack = 1)] struct BLEND { public byte Op, Flags, Alpha, Format; }
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr context);
  [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr h);
  [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr h, IntPtr dc);
  [DllImport("gdi32.dll")] static extern IntPtr CreateCompatibleDC(IntPtr dc);
  [DllImport("gdi32.dll")] static extern bool DeleteDC(IntPtr dc);
  [DllImport("gdi32.dll")] static extern IntPtr SelectObject(IntPtr dc, IntPtr o);
  [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr o);
  [DllImport("user32.dll")] static extern bool UpdateLayeredWindow(IntPtr h, IntPtr dst, ref PT pos, ref SZ size, IntPtr src, ref PT srcPos, int key, ref BLEND blend, int flags);
  [DllImport("user32.dll")] static extern bool ReleaseCapture();
  [DllImport("user32.dll")] static extern IntPtr SendMessage(IntPtr h, int msg, IntPtr w, IntPtr l);

  public static void Show(IntPtr window, Bitmap bmp, Point at) {
    IntPtr screen = GetDC(IntPtr.Zero), mem = CreateCompatibleDC(screen), hbmp = bmp.GetHbitmap(Color.FromArgb(0)), old = SelectObject(mem, hbmp);
    var pos = new PT { X = at.X, Y = at.Y }; var size = new SZ { W = bmp.Width, H = bmp.Height }; var zero = new PT();
    var blend = new BLEND { Alpha = 255, Format = 1 };
    UpdateLayeredWindow(window, screen, ref pos, ref size, mem, ref zero, 0, ref blend, 2);
    SelectObject(mem, old); DeleteObject(hbmp); DeleteDC(mem); ReleaseDC(IntPtr.Zero, screen);
  }
  public static void Drag(IntPtr window) { ReleaseCapture(); SendMessage(window, 0xA1, new IntPtr(2), IntPtr.Zero); }
}

static class Program {
  [STAThread]
  static void Main(string[] args) {
    // physical pixels on every monitor (-4 = per monitor v2); older Windows gets system awareness
    try { if (!Native.SetProcessDpiAwarenessContext(new IntPtr(-4))) Native.SetProcessDPIAware(); }
    catch (EntryPointNotFoundException) { Native.SetProcessDPIAware(); }
    Application.EnableVisualStyles();
    try {
      var cfg = Config.Load();
      var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), cfg.DataFolder);
      var url = "https://api.github.com/repos/" + cfg.Repo + "/releases?per_page=30";
      // while nothing is published, local.ps1 puts a release list here and the mod comes from this computer
      var local = Path.Combine(root, "local-releases.json");
      if (File.Exists(local)) url = new Uri(local).AbsoluteUri;
#if TEST
      if (args.Length >= 3) { url = args[0]; root = args[1]; }
      if (args.Length >= 3 && args[2] == "play") { new LauncherForm(cfg, root, url).PlayTest(); return; }
      if (args.Length >= 3 && args[2] != "window") { new LauncherForm(cfg, root, url).SelfTest(args[2]); return; }
#endif
      Application.Run(new LauncherForm(cfg, root, url));
    } catch (Exception e) {
#if TEST
      Console.WriteLine(e); Environment.Exit(1);
#endif
      MessageBox.Show(e.Message, "Launcher", MessageBoxButtons.OK, MessageBoxIcon.Error);
    }
  }
}
