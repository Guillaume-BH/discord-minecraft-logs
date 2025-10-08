package fr.nexoid.server;

import club.minnced.discord.webhook.WebhookClient;
import club.minnced.discord.webhook.WebhookClientBuilder;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.regex.Pattern;

public class SaverPlugin extends JavaPlugin {

    private WebhookClientBuilder webhookClientBuilder;
    private String webhookUrl;

    private static final Pattern IP_PATTERN = Pattern.compile(
            "\\b(\\d{1,3}\\.){3}\\d{1,3}\\b"
    );

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.webhookUrl = getConfig().getString("webhook-url");

        if (this.webhookUrl == null || this.webhookUrl.isEmpty()) {
            getLogger().severe("Webhook URL not configured! Disabling plugin.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.webhookClientBuilder = new WebhookClientBuilder(this.webhookUrl);
        getLogger().info("SaverPlugin enabled. Logs will be sent to Discord on shutdown.");
    }

    @Override
    public void onDisable() {
        getLogger().info("Commencing log backup and send to Discord...");
        CompletableFuture.runAsync(this::backupLogs)
                .thenAccept(v -> getLogger().info("Logs backup and send process completed."))
                .exceptionally(e -> {
                    getLogger().severe("Error during log backup: " + e.getMessage());
                    e.printStackTrace();
                    return null;
                });
    }

    private void backupLogs() {
        try {
            File logsDir = new File("logs");
            if (!logsDir.exists() || !logsDir.isDirectory()) {
                getLogger().warning("The logs directory does not exist.");
                return;
            }

            // Creating a temporary directory for masked logs
            File tempMaskedDir = Files.createTempDirectory("logs_masked").toFile();

            // Copying and masking IPs in log files
            for (File file : logsDir.listFiles()) {
                if (file.isFile() && file.getName().endsWith(".log")) {
                    File maskedFile = new File(tempMaskedDir, file.getName());
                    maskIps(file, maskedFile);
                }
            }

            // Name of the zip file with timestamp
            String timestamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(new Date());
            File zipFile = new File(logsDir, "logs-" + timestamp + ".zip");

            // Compressing the masked logs
            zipDirectory(tempMaskedDir, zipFile);

            // Send to Discord
            try (WebhookClient client = webhookClientBuilder.build()) {
                String message = getConfig().getString("message").replace("{timestamp}", timestamp);
                client.send(message);
                client.send(zipFile)
                        .thenAccept(msg -> {
                            getLogger().info("Logs successfully sent to Discord.");
                            zipFile.deleteOnExit();
                        })
                        .exceptionally(e -> {
                            getLogger().severe("Error sending logs to Discord: " + e.getMessage());
                            return null;
                        });
            }

            // Clean up temporary masked directory
            deleteDirectory(tempMaskedDir);

        } catch (Exception e) {
            getLogger().severe("Error during log backup: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void maskIps(File input, File output) {
        try (BufferedReader reader = new BufferedReader(new FileReader(input));
             BufferedWriter writer = new BufferedWriter(new FileWriter(output))) {

            String line;
            while ((line = reader.readLine()) != null) {
                String masked = IP_PATTERN.matcher(line).replaceAll("XXX.XXX.XXX.XXX");
                writer.write(masked);
                writer.newLine();
            }

        } catch (IOException e) {
            getLogger().warning("Error masking IPs in file " + input.getName() + ": " + e.getMessage());
        }
    }

    private void zipDirectory(File sourceDir, File zipFile) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(zipFile);
             ZipOutputStream zos = new ZipOutputStream(fos)) {
            zipFileRecursively(sourceDir, sourceDir.getName(), zos);
        }
    }

    private void zipFileRecursively(File fileToZip, String baseName, ZipOutputStream zos) throws IOException {
        if (fileToZip.isHidden()) return;

        if (fileToZip.isDirectory()) {
            File[] children = fileToZip.listFiles();
            if (children == null) return;

            if (children.length == 0) {
                zos.putNextEntry(new ZipEntry(baseName + "/"));
                zos.closeEntry();
            } else {
                for (File child : children) {
                    zipFileRecursively(child, baseName + "/" + child.getName(), zos);
                }
            }
        } else {
            try (FileInputStream fis = new FileInputStream(fileToZip)) {
                ZipEntry zipEntry = new ZipEntry(baseName);
                zos.putNextEntry(zipEntry);
                byte[] buffer = new byte[1024];
                int length;
                while ((length = fis.read(buffer)) >= 0) {
                    zos.write(buffer, 0, length);
                }
                zos.closeEntry();
            }
        }
    }

    private void deleteDirectory(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) deleteDirectory(f);
                else f.delete();
            }
        }
        dir.delete();
    }
}
