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
        Controls.Add(_webView);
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
                    ? "互传已打开。第一次输入网站密码后会自动记住。"
                    : "打开失败，请检查网络后按 F5 刷新。";
            };
            core.DownloadStarting += (_, e) =>
            {
                var downloads = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                    "Downloads");
                Directory.CreateDirectory(downloads);
                var fileName = Path.GetFileName(e.DownloadOperation.ResultFilePath);
                if (string.IsNullOrWhiteSpace(fileName))
                {
                    fileName = "互传文件";
                }
                e.ResultFilePath = UniquePath(Path.Combine(downloads, fileName));
                e.Handled = true;
                _status.Text = $"正在接收：{fileName}，保存到下载文件夹";
                e.DownloadOperation.StateChanged += (_, _) =>
                {
                    if (e.DownloadOperation.State == CoreWebView2DownloadState.Completed)
                    {
                        BeginInvoke(() => _status.Text = $"接收完成：{fileName}，已保存到下载文件夹");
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
