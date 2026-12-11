namespace DeskDeck.Companion;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        using var mutex = new Mutex(true, @"Local\DeskDeckCompanion.SingleInstance", out bool first);
        if (!first)
        {
            MessageBox.Show("DeskDeck Companion is already running. Look for its icon in the notification area.", "DeskDeck", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext(startMinimized: args.Contains("--minimized")));
    }
}
