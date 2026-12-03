import io.github.gd32assistant.domain.*;
import io.github.gd32assistant.template.*;
import io.github.gd32assistant.tools.*;

public class Smoke {
    public static void main(String[] args) {
        DeviceRepository repo = DeviceRepository.Companion.fromResources();
        DeviceDefinition d = repo.require("gd32f303cct6");
        System.out.println("device=" + d.getDisplayName() + " flash=" + d.getFlashBytes() + " ram=" + d.getRamBytes());

        ResourceTemplateSource src = new ResourceTemplateSource("gd32f303cc-v1");
        System.out.println("template files=" + src.manifest().getFiles().size());

        ProjectConfig cfg = new ProjectConfig(1, "gd32f303cc-v1", "1.0.0", "gd32f303cct6", ClockId.IRC8M, ProbeId.STLINK);
        ToolchainSnapshot tools = new ToolchainSnapshot("/usr/bin/cmake", "/usr/bin/ctest", "/usr/bin/ninja",
                "/usr/bin/python3", "/opt/gcc", "/opt/gcc/bin/arm-none-eabi-gdb", "/usr/bin/openocd", "/usr/share/openocd/scripts");
        PresetManager pm = new PresetManager();
        PresetManager.MergeResult res = pm.merge(null, cfg, tools);
        System.out.println("preset merge=" + res.getClass().getSimpleName());

        ProjectDetector det = new ProjectDetector(repo, new ProjectConfigStore());
        System.out.println("detector ready=" + det.getClass().getSimpleName());
    }
}
