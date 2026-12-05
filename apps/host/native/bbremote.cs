// bbremote — Bot Buddy's tiny remote-control helper for the laptop.
//
//   bbremote screen [fps] [quality] [scale]   JSON lines: {"w":W,"h":H,"jpeg":"<base64>"}
//   bbremote click X Y left|right             absolute screen pixels (X Y = "cur" clicks
//                                             where the cursor already is — trackpad tap)
//   bbremote move DX DY                       relative cursor move, screen pixels (trackpad)
//   bbremote type <text>                      unicode text injection
//   bbremote key <name>                       named key press (enter, esc, tab, …)
//   bbremote scroll <delta>                   vertical wheel
//   bbremote ping                             no-op input sanity check
//
// Built at runtime by the host with the system csc (no extra toolchain). Runs inside
// the owner's interactive session; input reaches the real desktop.

using System;
using System.Globalization;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

public static class BbRemote
{
    [StructLayout(LayoutKind.Sequential)]
    struct MOUSEINPUT { public int dx, dy, mouseData, dwFlags, time; public IntPtr dwExtraInfo; }

    [StructLayout(LayoutKind.Sequential)]
    struct KEYBDINPUT { public ushort wVk, wScan, dwFlags, time; public IntPtr dwExtraInfo; }

    [StructLayout(LayoutKind.Explicit)]
    struct INPUTUNION { [FieldOffset(0)] public MOUSEINPUT mi; [FieldOffset(0)] public KEYBDINPUT ki; }

    [StructLayout(LayoutKind.Sequential)]
    struct INPUT { public uint type; public INPUTUNION u; }

    const uint INPUT_MOUSE = 0, INPUT_KEYBOARD = 1;
    const int MOUSEEVENTF_MOVE = 0x0001, MOUSEEVENTF_ABSOLUTE = 0x8000,
              MOUSEEVENTF_LEFTDOWN = 0x0002, MOUSEEVENTF_LEFTUP = 0x0004,
              MOUSEEVENTF_RIGHTDOWN = 0x0008, MOUSEEVENTF_RIGHTUP = 0x0010,
              MOUSEEVENTF_WHEEL = 0x0800;
    const int KEYEVENTF_KEYUP = 0x0002, KEYEVENTF_UNICODE = 0x0004, KEYEVENTF_UNICODE_UP = 0x0008;

    [DllImport("user32.dll", SetLastError = true)]
    static extern uint SendInput(uint count, INPUT[] inputs, int size);

    [DllImport("user32.dll")]
    static extern bool SetProcessDPIAware();

    static Rectangle ScreenBounds()
    {
        SetProcessDPIAware();
        return SystemInformation.VirtualScreen;
    }

    static int Main(string[] args)
    {
        try
        {
            if (args.Length == 0) { Usage(); return 2; }
            SetProcessDPIAware();
            switch (args[0])
            {
                case "screen": Stream(args); return 0;
                case "click": Click(args); return 0;
                case "move": MoveBy(args); return 0;
                case "type": TypeText(args); return 0;
                case "key": Key(args); return 0;
                case "scroll": Scroll(args); return 0;
                case "ping": return 0;
                case "info":
                    var b = ScreenBounds();
                    Console.Out.WriteLine("{\"w\":" + b.Width + ",\"h\":" + b.Height + "}");
                    return 0;
                default: Usage(); return 2;
            }
        }
        catch (Exception error)
        {
            Console.Error.WriteLine(error.Message);
            return 1;
        }
    }

    static void Usage()
    {
        Console.Error.WriteLine("bbremote screen|click|move|type|key|scroll|info");
    }

    // ---- screen streaming -------------------------------------------------------

    static void Stream(string[] args)
    {
        // Invariant culture: the laptop may run a comma-decimal locale (fi-FI), where
        // double.Parse("0.6") would read as 6 and get clamped back to full size (P3).
        double fps = args.Length > 1 ? double.Parse(args[1], CultureInfo.InvariantCulture) : 2.0;
        long quality = args.Length > 2 ? long.Parse(args[2], CultureInfo.InvariantCulture) : 55;
        double scale = args.Length > 3 ? double.Parse(args[3], CultureInfo.InvariantCulture) : 1.0;
        if (fps <= 0 || fps > 10) fps = 2;
        if (quality <= 0 || quality > 95) quality = 55;
        if (scale <= 0 || scale > 1.5) scale = 1.0;

        var bounds = ScreenBounds();
        var jpegCodec = FindCodec(ImageFormat.Jpeg);
        var qualityParam = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, quality);
        var parameters = new EncoderParameters(1);
        parameters.Param[0] = qualityParam;

        var targetWidth = Math.Max(1, (int)(bounds.Width * scale));
        var targetHeight = Math.Max(1, (int)(bounds.Height * scale));
        var frameMs = (int)(1000 / fps);
        var stdout = Console.Out;
        var buffer = new StringBuilder(1 << 20);

        // Full-size capture each frame, then scale-DRAW into the target bitmap:
        // CopyFromScreen alone CROPS (1:1 block copy) when the target bitmap is smaller
        // than the screen — scale < 1 would show only the top-left corner (P3).
        using (var bitmap = new Bitmap(targetWidth, targetHeight, PixelFormat.Format24bppRgb))
        using (var full = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format24bppRgb))
        using (var graphics = Graphics.FromImage(bitmap))
        {
            graphics.CompositingQuality = CompositingQuality.HighSpeed;
            graphics.InterpolationMode = InterpolationMode.Low;
            while (true)
            {
                try
                {
                    using (var capture = Graphics.FromImage(full))
                    {
                        capture.CopyFromScreen(bounds.X, bounds.Y, 0, 0, new Size(bounds.Width, bounds.Height));
                    }
                    graphics.DrawImage(full, new Rectangle(0, 0, targetWidth, targetHeight), new Rectangle(0, 0, bounds.Width, bounds.Height), GraphicsUnit.Pixel);
                    using (var stream = new MemoryStream())
                    {
                        bitmap.Save(stream, jpegCodec, parameters);
                        buffer.Append("{\"w\":").Append(targetWidth)
                              .Append(",\"h\":").Append(targetHeight)
                              .Append(",\"jpeg\":\"").Append(Convert.ToBase64String(stream.ToArray()))
                              .Append("\"}");
                        stdout.WriteLine(buffer.ToString());
                        buffer.Length = 0;
                    }
                }
                catch
                {
                    // Session locking or a transient GDI error: keep the stream alive.
                }
                Thread.Sleep(frameMs);
            }
        }
    }

    static ImageCodecInfo FindCodec(ImageFormat format)
    {
        foreach (var codec in ImageCodecInfo.GetImageEncoders())
            if (codec.FormatID == format.Guid) return codec;
        throw new Exception("jpeg codec missing");
    }

    // ---- input ------------------------------------------------------------------

    static void Click(string[] args)
    {
        bool right = args.Length > 3 && args[3] == "right" || args.Length > 2 && args[2] == "right";
        int down = right ? MOUSEEVENTF_RIGHTDOWN : MOUSEEVENTF_LEFTDOWN;
        int up = right ? MOUSEEVENTF_RIGHTUP : MOUSEEVENTF_LEFTUP;

        if (args.Length > 1 && args[1] == "cur")
        {
            // Trackpad tap: press where the cursor already sits — no pre-move, so a tap can
            // never teleport the pointer back to a stale position.
            Send(new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = MouseInput(0, 0, down, 0) } });
            Thread.Sleep(30);
            Send(new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = MouseInput(0, 0, up, 0) } });
            return;
        }

        int x = int.Parse(args[1]);
        int y = int.Parse(args[2]);

        var bounds = ScreenBounds();
        int normX = (x * 65535) / Math.Max(1, bounds.Width - 1);
        int normY = (y * 65535) / Math.Max(1, bounds.Height - 1);

        Send(new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = MouseInput(normX, normY, MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE, 0) } });
        Thread.Sleep(20);
        Send(new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = MouseInput(0, 0, down, 0) } });
        Thread.Sleep(30);
        Send(new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = MouseInput(0, 0, up, 0) } });
    }

    // Relative cursor move in whole screen pixels (the trackpad's finger deltas). The target
    // is computed from the CURRENT cursor and sent as an ABSOLUTE normalized move: SendInput's
    // relative moves pass through Windows pointer ballistics ("enhance pointer precision"),
    // which make the same finger distance land differently depending on flick speed — absolute
    // moves bypass that, so the phone's drag gain stays constant.
    static void MoveBy(string[] args)
    {
        int dx = int.Parse(args[1]);
        int dy = int.Parse(args[2]);
        var bounds = ScreenBounds();
        var cursor = Cursor.Position;
        int x = Math.Max(bounds.X, Math.Min(bounds.X + bounds.Width - 1, cursor.X + dx));
        int y = Math.Max(bounds.Y, Math.Min(bounds.Y + bounds.Height - 1, cursor.Y + dy));
        int normX = ((x - bounds.X) * 65535) / Math.Max(1, bounds.Width - 1);
        int normY = ((y - bounds.Y) * 65535) / Math.Max(1, bounds.Height - 1);
        Send(new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = MouseInput(normX, normY, MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE, 0) } });
    }

    static MOUSEINPUT MouseInput(int dx, int dy, int flags, int wheel)
    {
        var mi = new MOUSEINPUT { dx = dx, dy = dy, mouseData = wheel, dwFlags = flags, time = 0, dwExtraInfo = IntPtr.Zero };
        return mi;
    }

    static void TypeText(string[] args)
    {
        if (args.Length < 2) return;
        var text = string.Join(" ", args, 1, args.Length - 1);
        foreach (var ch in text)
        {
            var scan = (ushort)ch;
            var down = new INPUT { type = INPUT_KEYBOARD, u = new INPUTUNION { ki = new KEYBDINPUT { wScan = scan, dwFlags = KEYEVENTF_UNICODE } } };
            var up = new INPUT { type = INPUT_KEYBOARD, u = new INPUTUNION { ki = new KEYBDINPUT { wScan = scan, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_UNICODE_UP } } };
            Send(new[] { down, up });
        }
    }

    static ushort KeyCode(string name)
    {
        switch (name.ToLowerInvariant())
        {
            case "enter": case "return": return 0x0D;
            case "esc": case "escape": return 0x1B;
            case "tab": return 0x09;
            case "backspace": return 0x08;
            case "delete": case "del": return 0x2E;
            case "home": return 0x24;
            case "end": return 0x23;
            case "pageup": return 0x21;
            case "pagedown": return 0x22;
            case "up": return 0x26;
            case "down": return 0x28;
            case "left": return 0x25;
            case "right": return 0x27;
            case "win": case "meta": return 0x5B;
            case "ctrl": case "control": return 0x11;
            case "alt": return 0x12;
            case "shift": return 0x10;
            case "space": return 0x20;
            default: return (ushort)0;
        }
    }

    static void Key(string[] args)
    {
        if (args.Length < 2) return;
        var vk = KeyCode(args[1]);
        if (vk == 0) throw new Exception("unknown key: " + args[1]);
        Send(new INPUT { type = INPUT_KEYBOARD, u = new INPUTUNION { ki = new KEYBDINPUT { wVk = vk } } });
        Thread.Sleep(15);
        Send(new INPUT { type = INPUT_KEYBOARD, u = new INPUTUNION { ki = new KEYBDINPUT { wVk = vk, dwFlags = KEYEVENTF_KEYUP } } });
    }

    static void Scroll(string[] args)
    {
        int delta = args.Length > 1 ? int.Parse(args[1]) : -120;
        Send(new INPUT { type = INPUT_MOUSE, u = new INPUTUNION { mi = MouseInput(0, 0, MOUSEEVENTF_WHEEL, delta) } });
    }

    static uint Send(INPUT input) { return SendInput(1, new[] { input }, Marshal.SizeOf(typeof(INPUT))); }
    static uint Send(INPUT[] inputs) { return SendInput((uint)inputs.Length, inputs, Marshal.SizeOf(typeof(INPUT))); }
}
