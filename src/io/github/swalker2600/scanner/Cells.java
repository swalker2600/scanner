package io.github.swalker2600.scanner;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.SubscriptionManager;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Prints the cell towers around every 8 seconds, until its input closes. Not a part of the app: a program of its own that runs as
 * Android's shell, so it also works while Location is off or fake:
 * CLASSPATH=scanner.apk app_process / io.github.swalker2600.scanner.Cells
 */
public final class Cells {
    public static void main(String[] args) throws Exception {
        Thread end = new Thread(() -> {
            try {
                while (System.in.read() >= 0) { }
            } catch (IOException e) {
                // the same as the end
            }
            System.exit(0);
        });
        end.start();
        Object phone = Class.forName("com.android.internal.telephony.ITelephony$Stub").getMethod("asInterface", IBinder.class)
                .invoke(null, Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "phone"));
        String callback = "android.telephony.ICellInfoCallback";
        Method ask = phone.getClass().getMethod("requestCellInfoUpdate", int.class, Class.forName(callback), String.class, String.class);
        Method wrap = Class.forName(callback + "$Stub").getMethod("asInterface", IBinder.class);
        Binder answer = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code != 1 && code != 2) return false;
                data.enforceInterface(callback);
                if (code == 1) print(data.createTypedArrayList(CellInfo.CREATOR));
                else System.out.println("ERROR The modem didn't answer (error " + data.readInt() + ")");
                return true;
            }
        };
        while (true) {
            try {
                ask.invoke(phone, SubscriptionManager.getDefaultSubscriptionId(), wrap.invoke(null, answer), "com.android.shell", null);
            } catch (ReflectiveOperationException e) {
                System.out.println("ERROR " + (e.getCause() == null ? e : e.getCause()));
            }
            Thread.sleep(8000);
        }
    }

    private static synchronized void print(List<CellInfo> cells) {
        for (String l : lines(cells)) System.out.println("CELL " + l);
        System.out.println("END");
    }

    /** Each tower as: kind network area cell code channel dBm connected. Also used by the app itself when it has no root. */
    static List<String> lines(List<CellInfo> cells) {
        List<String> out = new ArrayList<>();
        for (CellInfo i : cells == null ? List.<CellInfo>of() : cells) {
            String kind, mcc, mnc;
            long area, cell;
            int code, channel;
            if (i instanceof CellInfoLte l) {
                CellIdentityLte c = l.getCellIdentity();
                kind = "LTE"; mcc = c.getMccString(); mnc = c.getMncString(); area = c.getTac(); cell = c.getCi();
                code = c.getPci(); channel = c.getEarfcn();
            } else if (i instanceof CellInfoNr r) {
                CellIdentityNr c = (CellIdentityNr) r.getCellIdentity();
                kind = "5G"; mcc = c.getMccString(); mnc = c.getMncString(); area = c.getTac(); cell = c.getNci();
                code = c.getPci(); channel = c.getNrarfcn();
            } else if (i instanceof CellInfoWcdma w) {
                CellIdentityWcdma c = w.getCellIdentity();
                kind = "3G"; mcc = c.getMccString(); mnc = c.getMncString(); area = c.getLac(); cell = c.getCid();
                code = c.getPsc(); channel = c.getUarfcn();
            } else if (i instanceof CellInfoGsm g) {
                CellIdentityGsm c = g.getCellIdentity();
                kind = "2G"; mcc = c.getMccString(); mnc = c.getMncString(); area = c.getLac(); cell = c.getCid();
                code = c.getBsic(); channel = c.getArfcn();
            } else {
                continue;
            }
            // Neighboring towers often come without a number, only with their short code and channel
            boolean numbered = cell != CellInfo.UNAVAILABLE && cell != CellInfo.UNAVAILABLE_LONG;
            out.add(kind + " " + (mcc == null || mnc == null ? "-" : mcc + "-" + mnc) + " "
                    + (numbered ? area + " " + cell : "- -") + " " + code + " " + channel + " " + i.getCellSignalStrength().getDbm() + " " + (i.isRegistered() ? "connected" : "near"));
        }
        return out;
    }
}
