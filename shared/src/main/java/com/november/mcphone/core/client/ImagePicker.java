package com.november.mcphone.core.client;

import com.november.mcphone.MCphone;
import net.minecraft.network.chat.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileFilter;
import javax.swing.filechooser.FileView;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * 选一张图 —— 优先拉起系统原生的文件选择对话框（Windows 资源管理器 OpenFileDialog /
 * macOS Finder / Linux zenity 或 kdialog），不可用时再回退到 Swing {@link JFileChooser}。
 *
 * <h2>为什么改为独立进程拉起系统原生选择器</h2>
 *
 * 原先在 JVM 内把 {@link JFileChooser} 同时塞进 {@link JFrame} 再调 {@code showOpenDialog(frame)}，
 * 既会造出双窗口并触发组件重挂，在无 FlatLaf 的 Forge/NeoForge（走 WindowsLookAndFeel）下也容易
 * 在选过一次之后出现焦点沉底或 EDT 卡死，表现为“选一次就不能再选”。
 *
 * Windows 侧通过 STA 模式的独立 PowerShell 进程创建带 {@code TopMost} 隐藏宿主窗体的
 * {@code System.Windows.Forms.OpenFileDialog}（现代资源管理器对话框）：
 * <ul>
 *   <li>每次调用都是独立短生命周期进程，不污染 JVM 的 AWT/Swing/COM 状态，反复选择始终可用；</li>
 *   <li>默认筛选可选格式，支持中文与任意 Unicode 路径（通过环境变量传参、UTF-8 临时文件回传）；</li>
 *   <li>不受启动器 {@code -Djava.awt.headless=true} 影响；</li>
 *   <li>带并发重入锁 {@link #PICKING}，防止一次未关时重复拉起多个窗口。</li>
 * </ul>
 */
public final class ImagePicker {

    static final List<String> DEFAULT_EXTENSIONS = List.of("png", "jpg", "jpeg", "gif", "bmp");

    private static final String ENV_TITLE = "MCPHONE_PICKER_TITLE";
    private static final String ENV_FILTER = "MCPHONE_PICKER_FILTER";
    private static final String ENV_DIR = "MCPHONE_PICKER_DIR";
    private static final String ENV_OUT = "MCPHONE_PICKER_OUT";

    /**
     * Windows 原生资源管理器打开文件对话框脚本。
     * 通过 -EncodedCommand 传入，避免命令行引号与管道符转义问题；
     * 文本参数走环境变量，结果写 UTF-8 无 BOM 临时文件，避免控制台代码页乱码。
     */
    private static final String WINDOWS_PICKER_SCRIPT = String.join("\n",
            "Add-Type -AssemblyName System.Windows.Forms",
            "Add-Type -AssemblyName System.Drawing",
            "[System.Windows.Forms.Application]::EnableVisualStyles()",
            "$owner = New-Object System.Windows.Forms.Form",
            "$owner.TopMost = $true",
            "$owner.ShowInTaskbar = $false",
            "$owner.FormBorderStyle = [System.Windows.Forms.FormBorderStyle]::None",
            "$owner.StartPosition = [System.Windows.Forms.FormStartPosition]::Manual",
            "$owner.Location = New-Object System.Drawing.Point(-32000, -32000)",
            "$owner.Size = New-Object System.Drawing.Size(1, 1)",
            "$owner.Opacity = 0.0",
            "$owner.Show()",
            "$owner.BringToFront()",
            "$owner.Activate()",
            "$dialog = $null",
            "try {",
            "    $dialog = New-Object System.Windows.Forms.OpenFileDialog",
            "    if ($env:MCPHONE_PICKER_TITLE) { $dialog.Title = $env:MCPHONE_PICKER_TITLE }",
            "    if ($env:MCPHONE_PICKER_FILTER) { $dialog.Filter = $env:MCPHONE_PICKER_FILTER }",
            "    $dialog.FilterIndex = 1",
            "    if ($env:MCPHONE_PICKER_DIR -and (Test-Path -LiteralPath $env:MCPHONE_PICKER_DIR -PathType Container)) {",
            "        $dialog.InitialDirectory = $env:MCPHONE_PICKER_DIR",
            "    }",
            "    $dialog.RestoreDirectory = $true",
            "    $dialog.Multiselect = $false",
            "    $dialog.CheckFileExists = $true",
            "    $dialog.CheckPathExists = $true",
            "    $dialog.DereferenceLinks = $true",
            "    if ($dialog.ShowDialog($owner) -eq [System.Windows.Forms.DialogResult]::OK) {",
            "        $utf8 = New-Object System.Text.UTF8Encoding($false)",
            "        [System.IO.File]::WriteAllText($env:MCPHONE_PICKER_OUT, $dialog.FileName, $utf8)",
            "    }",
            "} finally {",
            "    if ($dialog -ne $null) { $dialog.Dispose() }",
            "    $owner.Close()",
            "    $owner.Dispose()",
            "}"
    );

    private static final String WINDOWS_PICKER_ENCODED = Base64.getEncoder()
            .encodeToString(WINDOWS_PICKER_SCRIPT.getBytes(StandardCharsets.UTF_16LE));

    private static final AtomicBoolean PICKING = new AtomicBoolean(false);
    private static volatile Path lastDirectory;
    private static boolean lookAndFeelInstalled;

    private ImagePicker() {}

    /** 当前是否已有文件选择对话框处于打开状态 */
    public static boolean isPicking() {
        return PICKING.get();
    }

    /**
     * 选一张图。返回选中的路径，取消或失败返回 null。
     *
     * @param nameFilter 可选的额外过滤（如只收 {@code .png}）；null 表示收常见图片后缀
     */
    public static Path pickImage(Predicate<String> nameFilter) {
        List<String> extensions = resolveExtensions(nameFilter);
        Predicate<String> accept = nameFilter != null
                ? nameFilter
                : name -> matchesExtension(name, extensions);
        return pickImageInternal(extensions, accept);
    }

    /**
     * 选一张指定后缀的图片（如 {@code List.of("png")}）。返回选中的路径，取消或失败返回 null。
     */
    public static Path pickImage(List<String> extensions) {
        List<String> normalized = normalizeExtensions(extensions);
        return pickImageInternal(normalized, name -> matchesExtension(name, normalized));
    }

    private static Path pickImageInternal(List<String> extensions, Predicate<String> accept) {
        if (!PICKING.compareAndSet(false, true)) {
            return null;
        }
        try {
            String title = tr("mcphone.picker.title");
            String filterDesc = tr("mcphone.picker.filter.image");
            Path initialDir = initialDirectory();

            NativeResult nativeResult = pickWithNativeDialog(title, filterDesc, extensions, initialDir);
            Path picked;
            if (nativeResult.status == NativeStatus.SELECTED) {
                picked = nativeResult.path;
            } else if (nativeResult.status == NativeStatus.CANCELLED) {
                return null;
            } else {
                picked = pickWithSwing(title, filterDesc, extensions, accept, initialDir);
            }

            if (picked == null || !Files.isRegularFile(picked)) {
                return null;
            }
            Path fileName = picked.getFileName();
            if (fileName == null || !accept.test(fileName.toString())) {
                MCphone.LOGGER.warn("[MCphone] 所选文件格式不支持: {}", picked);
                return null;
            }

            Path parent = picked.getParent();
            if (parent != null && Files.isDirectory(parent)) {
                lastDirectory = parent;
            }
            return picked;
        } finally {
            PICKING.set(false);
        }
    }

    // ---- 原生系统文件选择器 ----

    private enum NativeStatus { SELECTED, CANCELLED, UNAVAILABLE }

    private record NativeResult(NativeStatus status, Path path) {
        static NativeResult selected(Path path) { return new NativeResult(NativeStatus.SELECTED, path); }
        static NativeResult cancelled() { return new NativeResult(NativeStatus.CANCELLED, null); }
        static NativeResult unavailable() { return new NativeResult(NativeStatus.UNAVAILABLE, null); }
    }

    private static NativeResult pickWithNativeDialog(String title, String filterDesc,
                                                     List<String> extensions, Path initialDir) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return pickWithWindowsExplorer(title, filterDesc, extensions, initialDir);
        }
        if (os.contains("mac")) {
            return pickWithMacOsFinder(title, extensions, initialDir);
        }
        return pickWithLinuxDialog(title, filterDesc, extensions, initialDir);
    }

    private static NativeResult pickWithWindowsExplorer(String title, String filterDesc,
                                                        List<String> extensions, Path initialDir) {
        Path outFile = null;
        try {
            outFile = Files.createTempFile("mcphone-picker-", ".txt");
            ProcessBuilder pb = new ProcessBuilder(
                    windowsPowerShellExecutable(),
                    "-NoProfile",
                    "-NonInteractive",
                    "-STA",
                    "-WindowStyle", "Hidden",
                    "-EncodedCommand", WINDOWS_PICKER_ENCODED
            );
            var env = pb.environment();
            env.put(ENV_TITLE, title);
            env.put(ENV_FILTER, buildWindowsFilter(filterDesc, extensions));
            if (initialDir != null) {
                env.put(ENV_DIR, initialDir.toAbsolutePath().normalize().toString());
            }
            env.put(ENV_OUT, outFile.toAbsolutePath().toString());
            pb.redirectErrorStream(true);

            Process process = pb.start();
            String output = readAllText(process.getInputStream());
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                MCphone.LOGGER.warn("[MCphone] Windows 文件选择器退出码 {}: {}", exitCode, output.trim());
                return NativeResult.unavailable();
            }

            String selected = Files.readString(outFile, StandardCharsets.UTF_8).trim();
            if (selected.isEmpty()) {
                return NativeResult.cancelled();
            }
            return NativeResult.selected(Path.of(selected));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NativeResult.cancelled();
        } catch (Exception e) {
            MCphone.LOGGER.warn("[MCphone] 启动 Windows 资源管理器文件选择框失败，回退内置选择器: {}", e.getMessage());
            return NativeResult.unavailable();
        } finally {
            if (outFile != null) {
                try {
                    Files.deleteIfExists(outFile);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String windowsPowerShellExecutable() {
        String systemRoot = System.getenv("SystemRoot");
        if (systemRoot != null && !systemRoot.isEmpty()) {
            Path candidate = Path.of(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            if (Files.isRegularFile(candidate)) {
                return candidate.toString();
            }
        }
        return "powershell.exe";
    }

    private static NativeResult pickWithMacOsFinder(String title, List<String> extensions, Path initialDir) {
        try {
            StringBuilder script = new StringBuilder("POSIX path of (choose file");
            script.append(" with prompt \"").append(escapeAppleScript(title)).append("\"");
            if (!extensions.isEmpty()) {
                script.append(" of type {");
                for (int i = 0; i < extensions.size(); i++) {
                    if (i > 0) script.append(", ");
                    script.append("\"").append(escapeAppleScript(extensions.get(i))).append("\"");
                }
                script.append("}");
            }
            if (initialDir != null) {
                script.append(" default location POSIX file \"")
                        .append(escapeAppleScript(initialDir.toAbsolutePath().normalize().toString()))
                        .append("\"");
            }
            script.append(")");

            ProcessBuilder pb = new ProcessBuilder("osascript", "-e", script.toString());
            pb.redirectErrorStream(true);
            Process process = pb.start();
            String output = readAllText(process.getInputStream()).trim();
            int exitCode = process.waitFor();
            if (exitCode == 0) {
                return output.isEmpty() ? NativeResult.cancelled() : NativeResult.selected(Path.of(output));
            }
            if (output.contains("-128")) {
                return NativeResult.cancelled();
            }
            MCphone.LOGGER.warn("[MCphone] macOS 文件选择器失败 ({}): {}", exitCode, output);
            return NativeResult.unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NativeResult.cancelled();
        } catch (Exception e) {
            MCphone.LOGGER.warn("[MCphone] 启动 macOS 文件选择器失败: {}", e.getMessage());
            return NativeResult.unavailable();
        }
    }

    private static NativeResult pickWithLinuxDialog(String title, String filterDesc,
                                                    List<String> extensions, Path initialDir) {
        NativeResult zenity = pickWithZenity(title, filterDesc, extensions, initialDir);
        if (zenity.status != NativeStatus.UNAVAILABLE) return zenity;
        return pickWithKdialog(title, filterDesc, extensions, initialDir);
    }

    private static NativeResult pickWithZenity(String title, String filterDesc,
                                               List<String> extensions, Path initialDir) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add("zenity");
            cmd.add("--file-selection");
            cmd.add("--title=" + title);
            if (initialDir != null) {
                cmd.add("--filename=" + initialDir.toAbsolutePath().normalize() + File.separator);
            }
            if (!extensions.isEmpty()) {
                StringBuilder filter = new StringBuilder(filterDesc).append(" |");
                for (String ext : extensions) {
                    filter.append(" *.").append(ext).append(" *.").append(ext.toUpperCase(Locale.ROOT));
                }
                cmd.add("--file-filter=" + filter);
            }
            ProcessBuilder pb = new ProcessBuilder(cmd);
            Process process = pb.start();
            String stdout = readAllText(process.getInputStream()).trim();
            int exitCode = process.waitFor();
            if (exitCode == 0) {
                return stdout.isEmpty() ? NativeResult.cancelled() : NativeResult.selected(Path.of(stdout));
            }
            if (exitCode == 1) {
                return NativeResult.cancelled();
            }
            return NativeResult.unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NativeResult.cancelled();
        } catch (IOException e) {
            return NativeResult.unavailable();
        }
    }

    private static NativeResult pickWithKdialog(String title, String filterDesc,
                                                List<String> extensions, Path initialDir) {
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add("kdialog");
            cmd.add("--title");
            cmd.add(title);
            cmd.add("--getopenfilename");
            cmd.add(initialDir != null ? initialDir.toAbsolutePath().normalize().toString() : ".");
            if (!extensions.isEmpty()) {
                StringBuilder patterns = new StringBuilder();
                for (int i = 0; i < extensions.size(); i++) {
                    if (i > 0) patterns.append(' ');
                    patterns.append("*.").append(extensions.get(i));
                }
                cmd.add(filterDesc + " (" + patterns + ")");
            }
            ProcessBuilder pb = new ProcessBuilder(cmd);
            Process process = pb.start();
            String stdout = readAllText(process.getInputStream()).trim();
            int exitCode = process.waitFor();
            if (exitCode == 0) {
                return stdout.isEmpty() ? NativeResult.cancelled() : NativeResult.selected(Path.of(stdout));
            }
            if (exitCode == 1) {
                return NativeResult.cancelled();
            }
            return NativeResult.unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return NativeResult.cancelled();
        } catch (IOException e) {
            return NativeResult.unavailable();
        }
    }

    private static String escapeAppleScript(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String readAllText(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = stream.read(chunk)) >= 0) {
                buffer.write(chunk, 0, n);
            }
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }

    // ---- Swing 回退实现（仅当原生选择器不可用时使用） ----

    private static Path pickWithSwing(String title, String filterDesc, List<String> extensions,
                                      Predicate<String> accept, Path initialDir) {
        // 第二道防线：启动器可能带 -Djava.awt.headless=true
        System.setProperty("java.awt.headless", "false");

        AtomicReference<Path> result = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);

        SwingUtilities.invokeLater(() -> {
            try {
                result.set(showSwingChooser(title, filterDesc, extensions, accept, initialDir));
            } catch (Throwable t) {
                MCphone.LOGGER.warn("[MCphone] 文件选择器失败", t);
            } finally {
                done.countDown();
            }
        });

        try {
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return result.get();
    }

    private static Path showSwingChooser(String title, String filterDesc, List<String> extensions,
                                         Predicate<String> accept, Path initialDir) {
        installLookAndFeel();

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(title);
        chooser.setAcceptAllFileFilterUsed(false);
        String label = formatFilterLabel(filterDesc, extensions);
        chooser.setFileFilter(new FileFilter() {
            @Override
            public boolean accept(File file) {
                return file.isDirectory() || accept.test(file.getName());
            }

            @Override
            public String getDescription() {
                return label;
            }
        });

        if (initialDir != null) {
            chooser.setCurrentDirectory(initialDir.toFile());
        }
        switchToDetailsView(chooser);
        chooser.setFileView(new ThumbnailFileView(chooser));
        chooser.setAccessory(previewPane(chooser));

        // 仅将隐藏的无边框置顶窗口作为 showOpenDialog 的父窗体，不再把 chooser 先 add 进 frame，
        // 避免原实现里“双窗口 + 组件重挂”导致的第二次打不开/卡死问题。
        JFrame owner = new JFrame(title);
        owner.setUndecorated(true);
        owner.setType(Window.Type.UTILITY);
        owner.setSize(0, 0);
        owner.setLocationRelativeTo(null);
        owner.setAlwaysOnTop(true);
        owner.setVisible(true);
        owner.toFront();

        Path result = null;
        try {
            if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) {
                File file = chooser.getSelectedFile();
                if (file != null && file.isFile()) {
                    result = file.toPath();
                }
            }
        } finally {
            owner.dispose();
        }
        return result;
    }

    // ---- 格式筛选与辅助 ----

    /** 常见图片后缀。与 {@link ImageCodec} 能读的一致（webp 读不了，故意不收） */
    public static boolean isImageName(String name) {
        return matchesExtension(name, DEFAULT_EXTENSIONS);
    }

    static List<String> resolveExtensions(Predicate<String> nameFilter) {
        if (nameFilter == null) return DEFAULT_EXTENSIONS;
        List<String> matched = new ArrayList<>();
        for (String ext : DEFAULT_EXTENSIONS) {
            if (nameFilter.test("sample." + ext)) {
                matched.add(ext);
            }
        }
        return matched.isEmpty() ? DEFAULT_EXTENSIONS : List.copyOf(matched);
    }

    static List<String> normalizeExtensions(List<String> raw) {
        if (raw == null || raw.isEmpty()) return DEFAULT_EXTENSIONS;
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : raw) {
            if (item == null) continue;
            String clean = item.trim().toLowerCase(Locale.ROOT);
            while (clean.startsWith(".")) {
                clean = clean.substring(1);
            }
            if (!clean.isEmpty() && clean.matches("[a-z0-9]+")) {
                normalized.add(clean);
            }
        }
        return normalized.isEmpty() ? DEFAULT_EXTENSIONS : List.copyOf(normalized);
    }

    static boolean matchesExtension(String name, List<String> extensions) {
        if (name == null || extensions == null || extensions.isEmpty()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : extensions) {
            if (lower.endsWith("." + ext)) return true;
        }
        return false;
    }

    /** 构造 Windows OpenFileDialog 的 Filter 字符串，例如 {@code 图片文件 (*.png)|*.png} */
    static String buildWindowsFilter(String description, List<String> extensions) {
        List<String> exts = normalizeExtensions(extensions);
        String safeDesc = (description == null || description.isBlank() ? "Image files" : description)
                .replace('|', ' ')
                .trim();
        StringBuilder patterns = new StringBuilder();
        for (int i = 0; i < exts.size(); i++) {
            if (i > 0) patterns.append(';');
            patterns.append("*.").append(exts.get(i));
        }
        return safeDesc + " (" + patterns + ")|" + patterns;
    }

    private static String formatFilterLabel(String description, List<String> extensions) {
        List<String> exts = normalizeExtensions(extensions);
        StringBuilder patterns = new StringBuilder();
        for (int i = 0; i < exts.size(); i++) {
            if (i > 0) patterns.append(", ");
            patterns.append("*.").append(exts.get(i));
        }
        return description + " (" + patterns + ")";
    }

    private static void installLookAndFeel() {
        if (lookAndFeelInstalled) return;
        lookAndFeelInstalled = true;

        try {
            Class<?> laf = Class.forName("com.formdev.flatlaf.FlatLightLaf");
            UIManager.setLookAndFeel((javax.swing.LookAndFeel) laf.getDeclaredConstructor().newInstance());
            return;
        } catch (Throwable t) {
            MCphone.LOGGER.warn("[MCphone] FlatLaf 不可用，退回系统外观", t);
        }
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Throwable t2) {
            MCphone.LOGGER.warn("[MCphone] 系统外观也不可用，保持 Swing 默认", t2);
        }
    }

    /** 优先回到上次选图目录，否则从 Pictures / 图片 / 主目录开始 */
    private static Path initialDirectory() {
        Path remembered = lastDirectory;
        if (remembered != null && Files.isDirectory(remembered)) {
            return remembered;
        }
        String home = System.getProperty("user.home");
        if (home == null || home.isEmpty()) return null;
        Path pictures = Path.of(home, "Pictures");
        if (Files.isDirectory(pictures)) return pictures;
        Path localized = Path.of(home, "图片");
        if (Files.isDirectory(localized)) return localized;
        Path homeDir = Path.of(home);
        return Files.isDirectory(homeDir) ? homeDir : null;
    }

    private static void switchToDetailsView(JFileChooser chooser) {
        Action details = chooser.getActionMap().get("viewTypeDetails");
        if (details != null) {
            details.actionPerformed(new ActionEvent(chooser, ActionEvent.ACTION_PERFORMED,
                    "viewTypeDetails"));
        }
    }

    //  右侧大图预览（Swing 回退用）

    private static JComponent previewPane(JFileChooser chooser) {
        JLabel preview = new JLabel(tr("mcphone.picker.preview.none"), SwingConstants.CENTER);
        preview.setPreferredSize(new Dimension(160, 160));
        preview.setHorizontalAlignment(SwingConstants.CENTER);
        preview.setVerticalAlignment(SwingConstants.CENTER);
        preview.setForeground(new Color(0xFF8A8F98));
        preview.setOpaque(true);
        preview.setBackground(new Color(0xFFF2F3F5));

        chooser.addPropertyChangeListener(JFileChooser.SELECTED_FILE_CHANGED_PROPERTY, event -> {
            if (event.getNewValue() instanceof File file) {
                showPreview(preview, file);
            }
        });

        JPanel pane = new JPanel(new BorderLayout());
        pane.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        pane.add(preview, BorderLayout.CENTER);
        return pane;
    }

    private static void showPreview(JLabel target, File file) {
        if (file == null || !file.isFile() || !isImageName(file.getName())) {
            target.setText(tr("mcphone.picker.preview.none"));
            target.setIcon(null);
            return;
        }
        target.setText(tr("mcphone.picker.preview.loading"));
        target.setIcon(null);

        Thread loader = new Thread(() -> {
            BufferedImage image = decode(file, 160, 160);
            SwingUtilities.invokeLater(() -> {
                if (image == null) {
                    target.setText(tr("mcphone.picker.preview.none"));
                    target.setIcon(null);
                } else {
                    target.setText(null);
                    target.setIcon(new ImageIcon(image));
                }
            });
        }, "MCphone-Preview");
        loader.setDaemon(true);
        loader.start();
    }

    //  缩略图（Swing 回退用）

    private static final class ThumbnailFileView extends FileView {
        private static final int THUMB_SIZE = 48;

        private static final ExecutorService LOADER = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "MCphone-Thumbnail");
            t.setDaemon(true);
            return t;
        });

        private final JFileChooser chooser;
        private final ConcurrentMap<String, ImageIcon> cache = new ConcurrentHashMap<>();
        private final Set<String> loading = ConcurrentHashMap.newKeySet();

        private ThumbnailFileView(JFileChooser chooser) {
            this.chooser = chooser;
        }

        @Override
        public Icon getIcon(File file) {
            if (file == null || !file.isFile() || !isImageName(file.getName())) return null;

            String key = file.getAbsolutePath();
            ImageIcon cached = cache.get(key);
            if (cached != null) return cached;
            if (!loading.add(key)) return null;

            LOADER.execute(() -> {
                BufferedImage image = decode(file, THUMB_SIZE, THUMB_SIZE);
                if (image != null) {
                    cache.put(key, new ImageIcon(image));
                }
                loading.remove(key);
                if (image != null) {
                    SwingUtilities.invokeLater(chooser::repaint);
                }
            });
            return null;
        }
    }

    /**
     * 按比例解到不超过 maxWidth×maxHeight。
     *
     * 用 {@code ImageReadParam.setSourceSubsampling} 让解码器【跳像素】而不是全解再缩——
     * 一张 4K 截图因此只解出几百个像素，EDT 上不会卡。
     * ImageIO 读不了的（webp 等）返回 null。
     */
    static BufferedImage decode(File file, int maxWidth, int maxHeight) {
        try (ImageInputStream in = ImageIO.createImageInputStream(file)) {
            if (in == null) return null;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;

            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                int sourceWidth = reader.getWidth(0);
                int sourceHeight = reader.getHeight(0);
                int step = Math.max(1, Math.min(
                        sourceWidth / Math.max(1, maxWidth),
                        sourceHeight / Math.max(1, maxHeight)));
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(step, step, 0, 0);
                return fit(reader.read(0, params), maxWidth, maxHeight);
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** 不放大小图：小图按原尺寸显示，糊掉不如小着看 */
    private static BufferedImage fit(BufferedImage source, int maxWidth, int maxHeight) {
        if (source == null) return null;

        double scale = Math.min(1.0D, Math.min(
                maxWidth / (double) source.getWidth(),
                maxHeight / (double) source.getHeight()));
        int targetWidth = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int targetHeight = Math.max(1, (int) Math.round(source.getHeight() * scale));

        BufferedImage fitted = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = fitted.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        return fitted;
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }
}
