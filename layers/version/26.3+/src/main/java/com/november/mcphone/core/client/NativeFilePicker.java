package com.november.mcphone.core.client;

import com.november.mcphone.MCphone;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDL_DialogFileCallback;
import org.lwjgl.sdl.SDL_DialogFileFilter;
import org.lwjgl.system.MemoryUtil;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 26.3+ 原生系统文件选择器 —— 直接调用 Minecraft 内置的 LWJGL SDL3 {@link SDLDialog}。
 *
 * <h2>为什么必须优先走 SDL3 而不是 AWT/Swing</h2>
 * <p>Minecraft 客户端的 {@code Main.<clinit>} 在进程启动最早期就会设置
 * {@code java.awt.headless=true}；一旦 AWT 在游戏加载阶段被任意代码触碰，
 * {@code GraphicsEnvironment} 会永久缓存 headless 状态，后续再改系统属性也无法打开
 * {@code JFrame} / {@code JFileChooser}（直接抛出 {@code HeadlessException}）。</p>
 *
 * <p>26.3 起 Minecraft 底层窗口系统已切换为 SDL3，自带跨平台原生文件对话框
 * （Windows Win32 {@code IFileOpenDialog}、macOS {@code NSOpenPanel}、Linux XDG Desktop Portal），
 * 零外部子进程、零额外原生动态库、完全不依赖 AWT，并且直接挂载到游戏主窗口。</p>
 */
public final class NativeFilePicker {

    private NativeFilePicker() {}

    /**
     * 通过 SDL3 弹出系统原生单文件打开对话框。
     *
     * <p>必须在后台线程调用（渲染线程调用会直接返回 {@code false} 避免死锁）；
     * 实际发起对话框会切回渲染线程执行以满足 SDL3 主线程要求，随后由本线程等待回调完成。</p>
     *
     * @return {@code true} 表示原生对话框已正常完成（{@code out.get()} 为所选路径，用户取消时为 {@code null}）；
     *         {@code false} 表示原生对话框不可用或失败，由调用方决定是否回退到 Swing。
     */
    public static boolean pickFile(String title, String filterDesc,
                                   List<String> extensions, Path initialDir,
                                   AtomicReference<Path> out) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) {
            return false;
        }
        if (mc.isSameThread()) {
            MCphone.LOGGER.warn("[MCphone] NativeFilePicker.pickFile 不能在渲染线程同步调用");
            return false;
        }

        String pattern = (extensions == null || extensions.isEmpty())
                ? "*"
                : String.join(";", extensions);
        String filterName = (filterDesc == null || filterDesc.isBlank())
                ? "Image files"
                : filterDesc.trim();

        // SDL3 约定：目录路径末尾带分隔符，避免某些平台将其末段误当成默认文件名。
        String location = null;
        if (initialDir != null && Files.isDirectory(initialDir)) {
            String abs = initialDir.toAbsolutePath().toString();
            location = abs.endsWith(File.separator) ? abs : abs + File.separator;
        }

        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean handled = new AtomicBoolean(false);
        final String finalLocation = location;

        mc.execute(() -> {
            ByteBuffer nameBuf = null;
            ByteBuffer patternBuf = null;
            SDL_DialogFileFilter.Buffer filters = null;
            int props = 0;
            SDL_DialogFileCallback callback = null;
            try {
                // SDL3 要求过滤器结构及内部字符串在异步回调触发前一直保持有效，因此使用堆内存并在回调结束时释放。
                nameBuf = MemoryUtil.memUTF8(filterName);
                patternBuf = MemoryUtil.memUTF8(pattern);
                filters = SDL_DialogFileFilter.calloc(1);
                filters.get(0).set(nameBuf, patternBuf);

                props = SDLProperties.SDL_CreateProperties();
                if (props == 0) {
                    MCphone.LOGGER.warn("[MCphone] SDL_CreateProperties 失败: {}", SDLError.SDL_GetError());
                    freeResources(0, null, filters, nameBuf, patternBuf);
                    done.countDown();
                    return;
                }

                SDLProperties.SDL_SetPointerProperty(props, SDLDialog.SDL_PROP_FILE_DIALOG_FILTERS_POINTER, filters.address());
                SDLProperties.SDL_SetNumberProperty(props, SDLDialog.SDL_PROP_FILE_DIALOG_NFILTERS_NUMBER, 1L);
                SDLProperties.SDL_SetPointerProperty(props, SDLDialog.SDL_PROP_FILE_DIALOG_WINDOW_POINTER, mc.getWindow().handle());
                SDLProperties.SDL_SetBooleanProperty(props, SDLDialog.SDL_PROP_FILE_DIALOG_MANY_BOOLEAN, false);
                if (title != null && !title.isBlank()) {
                    SDLProperties.SDL_SetStringProperty(props, SDLDialog.SDL_PROP_FILE_DIALOG_TITLE_STRING, title);
                }
                if (finalLocation != null && !finalLocation.isBlank()) {
                    SDLProperties.SDL_SetStringProperty(props, SDLDialog.SDL_PROP_FILE_DIALOG_LOCATION_STRING, finalLocation);
                }

                final ByteBuffer fName = nameBuf;
                final ByteBuffer fPattern = patternBuf;
                final SDL_DialogFileFilter.Buffer fFilters = filters;
                final AtomicReference<SDL_DialogFileCallback> cbRef = new AtomicReference<>();

                callback = SDL_DialogFileCallback.create((userdata, filelist, filter) -> {
                    try {
                        if (filelist == MemoryUtil.NULL) {
                            MCphone.LOGGER.warn("[MCphone] SDL 文件对话框失败: {}", SDLError.SDL_GetError());
                        } else {
                            handled.set(true);
                            long first = MemoryUtil.memGetAddress(filelist);
                            if (first != MemoryUtil.NULL) {
                                String selected = MemoryUtil.memUTF8(first);
                                if (selected != null && !selected.isBlank()) {
                                    out.set(Path.of(selected));
                                }
                            }
                        }
                    } catch (Throwable t) {
                        MCphone.LOGGER.warn("[MCphone] 解析 SDL 文件对话框结果失败", t);
                    } finally {
                        MemoryUtil.memFree(fName);
                        MemoryUtil.memFree(fPattern);
                        fFilters.free();
                        SDL_DialogFileCallback cb = cbRef.getAndSet(null);
                        if (cb != null) {
                            // 切回渲染线程后再释放 native callback，避免在回调执行栈内释放自身 closure。
                            mc.execute(cb::free);
                        }
                        done.countDown();
                    }
                });
                cbRef.set(callback);

                SDLDialog.SDL_ShowFileDialogWithProperties(
                        SDLDialog.SDL_FILEDIALOG_OPENFILE, callback, MemoryUtil.NULL, props);
                SDLProperties.SDL_DestroyProperties(props);
                props = 0;
            } catch (Throwable t) {
                MCphone.LOGGER.warn("[MCphone] 启动 SDL 文件对话框失败", t);
                freeResources(props, callback, filters, nameBuf, patternBuf);
                done.countDown();
            }
        });

        try {
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return handled.get();
    }

    private static void freeResources(int props, SDL_DialogFileCallback callback,
                                      SDL_DialogFileFilter.Buffer filters,
                                      ByteBuffer nameBuf, ByteBuffer patternBuf) {
        if (props != 0) SDLProperties.SDL_DestroyProperties(props);
        if (callback != null) callback.free();
        if (filters != null) filters.free();
        if (nameBuf != null) MemoryUtil.memFree(nameBuf);
        if (patternBuf != null) MemoryUtil.memFree(patternBuf);
    }
}
