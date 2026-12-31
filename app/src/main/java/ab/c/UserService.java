package ab.c;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

public class UserService extends IUserService.Stub {
    public UserService() {
    }

    public UserService(Context context) {
    }

    @Override
    public String run(String command) {
        try {
            Process process = new ProcessBuilder("/system/bin/sh", "-c", command)
                    .redirectErrorStream(true)
                    .start();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            InputStream in = process.getInputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                if (output.size() > 2097152) {
                    break;
                }
            }
            int rc = process.waitFor();
            return output.toString("UTF-8") + "\n__RC__=" + rc;
        } catch (Throwable t) {
            return "UserService error: " + t;
        }
    }

    @Override
    public void destroy() {
        System.exit(0);
    }
}
