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
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * 选一张图 —— 纯 JVM 内的 {@link JFileChooser}，以独立置顶隐藏 {@link JFrame} 为父窗体，
 * 避免依赖外部子进程（PowerShell / osascript / zenity 等）触发审核与安全风控，
 * 同时保持全屏 Minecraft 下能稳定浮到最上层并可反复打开。
 *
 * <h2>设计要点</h2>
 * <ul>
 *   <li>仅将隐藏的无边框置顶 {@link JFrame} 作为 {@code showOpenDialog(owner)} 的父窗体，
 *       不再把 {@link JFileChooser} 先 {@code add} 进 frame，避免“双窗口 + 组件重挂”导致第二次打不开；</li>
 *   <li>带并发重入锁 {@link #PICKING}，防止一次未关时重复拉起多个对话框；</li>
 *   <li>记忆上次选图目录 {@link #lastDirectory}，支持左侧缩略图与右侧大图预览；</li>
 *   <li>Fabric 侧可选使用无原生库的 FlatLaf 现代皮肤，其它目标退回系统外观，全程零外部进程、零原生二进制。</li>
 * </ul>
 */
public final class ImagePicker {

    static final List<String> DEFAULT_EXTENSIONS = List.of("png", "jpg", "jpeg", "gif", "bmp");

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

            AtomicReference<Path> nativePicked = new AtomicReference<>();
            Path picked = pickWithNativeDialog(title, filterDesc, extensions, initialDir, nativePicked)
                    ? nativePicked.get()
                    : pickWithSwing(title, filterDesc, extensions, accept, initialDir);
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

    // ---- 26.3+ SDL3 原生文件对话框（免疫 java.awt.headless=true） ----

    private static boolean pickWithNativeDialog(String title, String filterDesc,
                                                List<String> extensions, Path initialDir,
                                                AtomicReference<Path> out) {
        try {
            Class<?> nativeClass = Class.forName("com.november.mcphone.core.client.NativeFilePicker");
            Method method = nativeClass.getMethod("pickFile",
                    String.class, String.class, List.class, Path.class, AtomicReference.class);
            Object result = method.invoke(null, title, filterDesc, extensions, initialDir, out);
            return Boolean.TRUE.equals(result);
        } catch (ClassNotFoundException ignored) {
            // 26.2 及以下版本不挂 26.3+ 层，正常走 Swing 文件选择器。
            return false;
        } catch (Throwable t) {
            MCphone.LOGGER.warn("[MCphone] 原生文件选择器调用失败，回退 Swing", t);
            return false;
        }
    }

    // ---- Swing 文件选择器 ----

    private static Path pickWithSwing(String title, String filterDesc, List<String> extensions,
                                      Predicate<String> accept, Path initialDir) {
        // 第二道防线：启动器或 Minecraft Main 可能带 -Djava.awt.headless=true
        System.setProperty("java.awt.headless", "false");
        if (GraphicsEnvironment.isHeadless()) {
            MCphone.LOGGER.warn("[MCphone] 当前 JVM 处于 AWT headless 模式，无法弹出 Swing 文件选择器；请使用右上角「打开文件夹」放入图片");
            return null;
        }

        if (SwingUtilities.isEventDispatchThread()) {
            try {
                return showSwingChooser(title, filterDesc, extensions, accept, initialDir);
            } catch (Throwable t) {
                MCphone.LOGGER.warn("[MCphone] 文件选择器失败", t);
                return null;
            }
        }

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
        // 避免“双窗口 + 组件重挂”导致的第二次打不开/卡死问题。
        JFrame owner = new JFrame(title);
        owner.setUndecorated(true);
        owner.setType(Window.Type.UTILITY);
        owner.setSize(0, 0);
        owner.setLocationRelativeTo(null);
        owner.setAlwaysOnTop(true);
        owner.setVisible(true);
        owner.toFront();
        owner.requestFocus();

        Path result = null;
        try {
            if (chooser.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) {
                File file = chooser.getSelectedFile();
                if (file != null && file.isFile()) {
                    result = file.toPath();
                }
            }
        } finally {
            owner.setVisible(false);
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

    static String formatFilterLabel(String description, List<String> extensions) {
        List<String> exts = normalizeExtensions(extensions);
        String safeDesc = (description == null || description.isBlank() ? "Image files" : description).trim();
        StringBuilder patterns = new StringBuilder();
        for (int i = 0; i < exts.size(); i++) {
            if (i > 0) patterns.append(", ");
            patterns.append("*.").append(exts.get(i));
        }
        return safeDesc + " (" + patterns + ")";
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

    //  右侧大图预览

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

    //  缩略图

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
