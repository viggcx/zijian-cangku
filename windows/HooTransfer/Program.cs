using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace HooTransfer;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new MainForm());
    }
}

internal sealed class MainForm : Form
{
    private readonly WebView2 _webView = new();
    private readonly Label _status = new();
    private readonly Button _pickFolder = new();
    private readonly Button _openFolder = new();
    private string _saveFolder = LoadSaveFolder();

    private static string SaveFolderFile => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "HooTransfer", "save-folder.txt");
    private static string LoadSaveFolder()
    {
        try {
            if (File.Exists(SaveFolderFile)) {
                var v = File.ReadAllText(SaveFolderFile).Trim();
                if (!string.IsNullOrWhiteSpace(v)) { Directory.CreateDirectory(v); return v; }
            }
        } catch { }
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
    }
    private void SaveFolderChoice()
    {
        try { Directory.CreateDirectory(Path.GetDirectoryName(SaveFolderFile)!);
              File.WriteAllText(SaveFolderFile, _saveFolder); } catch { }
    }

    public MainForm()
    {
        Text = "互传";
        Width = 1180;
        Height = 820;
        MinimumSize = new Size(760, 560);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.White;

        _status.Dock = DockStyle.Bottom;
        _status.Height = 28;
        _status.TextAlign = ContentAlignment.MiddleLeft;
        _status.Padding = new Padding(10, 0, 0, 0);
        _status.Text = "正在打开互传…";
        _status.BackColor = Color.FromArgb(240, 247, 247);

        _webView.Dock = DockStyle.Fill;
        var toolbar = new FlowLayoutPanel { Dock = DockStyle.Top, Height = 52, Padding = new Padding(10, 8, 10, 8),
            BackColor = Color.FromArgb(240, 247, 247) };
        _pickFolder.Text = "选择保存位置";
        _pickFolder.Width = 160; _pickFolder.Height = 36; _pickFolder.Font = new Font(Font.FontFamily, 11);
        _openFolder.Text = "打开保存文件夹";
        _openFolder.Width = 170; _openFolder.Height = 36; _openFolder.Font = new Font(Font.FontFamily, 11);
        _pickFolder.Click += (_, _) =>
        {
            using var dlg = new FolderBrowserDialog { Description = "选择互传文件保存到哪里（选一次记住，以后自动存这里）",
                SelectedPath = Directory.Exists(_saveFolder) ? _saveFolder : "", UseDescriptionForTitle = true };
            if (dlg.ShowDialog(this) == DialogResult.OK && !string.IsNullOrWhiteSpace(dlg.SelectedPath))
            {
                _saveFolder = dlg.SelectedPath; Directory.CreateDirectory(_saveFolder); SaveFolderChoice();
                _status.Text = $"保存位置已记住：{_saveFolder}，以后收到自动存这里";
            }
        };
        _openFolder.Click += (_, _) =>
        {
            Directory.CreateDirectory(_saveFolder);
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(_saveFolder) { UseShellExecute = true });
        };
        toolbar.Controls.Add(_pickFolder); toolbar.Controls.Add(_openFolder);
        Controls.Add(_webView);
        Controls.Add(toolbar);
        Controls.Add(_status);

        Load += async (_, _) => await InitializeAsync();
    }

    private async Task InitializeAsync()
    {
        try
        {
            var userDataFolder = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "HooTransfer",
                "WebView2");
            Directory.CreateDirectory(userDataFolder);

            var environment = await CoreWebView2Environment.CreateAsync(userDataFolder: userDataFolder);
            await _webView.EnsureCoreWebView2Async(environment);

            var core = _webView.CoreWebView2;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.AreDefaultContextMenusEnabled = true;
            core.Settings.AreDevToolsEnabled = false;
            core.NavigationStarting += (_, _) => _status.Text = "正在打开…";
            core.NavigationCompleted += (_, e) =>
            {
                _status.Text = e.IsSuccess
                    ? $"互传已打开。保存位置：{_saveFolder}（点上方按钮可改，选一次记住）"
                    : "打开失败，请检查网络后按 F5 刷新。";
            };
            core.DownloadStarting += (_, e) =>
            {
                var downloads = _saveFolder;
                Directory.CreateDirectory(downloads);
                var fileName = Path.GetFileName(e.DownloadOperation.ResultFilePath);
                if (string.IsNullOrWhiteSpace(fileName))
                {
                    fileName = "互传文件";
                }
                e.ResultFilePath = UniquePath(Path.Combine(downloads, fileName));
                e.Handled = true;
                _status.Text = $"正在接收：{fileName}，保存到 {_saveFolder}";
                e.DownloadOperation.StateChanged += (_, _) =>
                {
                    if (e.DownloadOperation.State == CoreWebView2DownloadState.Completed)
                    {
                        BeginInvoke(() => _status.Text = $"接收完成：{fileName}，已保存到 {_saveFolder}");
                    }
                    else if (e.DownloadOperation.State == CoreWebView2DownloadState.Interrupted)
                    {
                        BeginInvoke(() => _status.Text = $"接收失败：{fileName}，请重试");
                    }
                };
            };
            core.NewWindowRequested += (_, e) =>
            {
                e.Handled = true;
                core.Navigate(e.Uri);
            };

            KeyPreview = true;
            KeyDown += (_, e) =>
            {
                if (e.KeyCode == Keys.F5)
                {
                    core.Reload();
                }
            };

            core.Navigate("https://eee.xyz.ci/");
        }
        catch (Exception ex)
        {
            _status.Text = "启动失败";
            MessageBox.Show(
                "互传启动失败。\n\n请确认电脑已安装 Microsoft Edge WebView2 Runtime，然后重新打开。\n\n" + ex.Message,
                "互传",
                MessageBoxButtons.OK,
                MessageBoxIcon.Error);
        }
    }

    private static string UniquePath(string path)
    {
        if (!File.Exists(path))
        {
            return path;
        }
        var folder = Path.GetDirectoryName(path) ?? "";
        var name = Path.GetFileNameWithoutExtension(path);
        var ext = Path.GetExtension(path);
        for (var i = 1; ; i++)
        {
            var candidate = Path.Combine(folder, $"{name} ({i}){ext}");
            if (!File.Exists(candidate))
            {
                return candidate;
            }
        }
    }
}
