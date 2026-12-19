## Can Pixel Launcher Mods work without root?

Unfortunately not. The core features of Pixel Launcher Mods, including changing app icons and labels,
requires root access to access and modify the database files for the Pixel Launcher.

## Why do the Hide Apps and Widget Replacement options require a Magisk module?

These options use a system feature called Runtime Resource Overlays (RROs), to 'overlay' (replace)
resources in the Pixel Launcher. Overlays must be installed as system apps, so a Magisk module is
required. Once installed, Pixel Launcher Mods can build and install dynamically generated overlays
on top of this system app, without needing to reboot or reinstall a module.

## I've uninstalled Pixel Launcher Mods but my custom icons & labels, hidden apps or widget changes persist?

This happens as Pixel Launcher Mods applies changes directly to the Pixel Launcher databases, so 
even if you uninstall Pixel Launcher Mods, the icons will still remain until the icon cache is 
reloaded.

The easiest way to fix this is to reinstall Pixel Launcher Mods, and use the reset option in
More > Advanced > Reset. After doing this, disable widget replacement, deselect all your hidden apps
and apply changes.

You may then uninstall Pixel Launcher Mods again.

If reinstalling Pixel Launcher Mods is not an option, you must reset the changes manually. 

Using a terminal, such as Termux, run these commands:

```bash
su
cd /data/data/com.google.android.apps.nexuslauncher/databases
rm app_icons*
settings delete global SEARCH_PROVIDER_PACKAGE_NAME
```

On a device that has become unrooted (for example after an update), you **must** clear the data of 
the Pixel Launcher. This will reset your home screen layout.

## After using the Hide Clock option, the clock does not re-appear, even when the option is disabled!

This is caused by the system not responding correctly to the settings change. To reset it, you must 
run this command using either a root terminal, or using ADB from a computer, and reboot:

```bash
settings delete secure icon_blacklist
```

## After using Pixel Launcher Mods, I see a different search widget on a launcher that isn't the Pixel Launcher!

This is caused by the method used to replace the Search Box. To reset it, you must run this command 
using either a root terminal, or using ADB from a computer, and reboot:

```bash
settings delete global SEARCH_PROVIDER_PACKAGE_NAME
```

## Why can I not use custom themed icons on Android 12?

This is a restriction of Android 12, which does not actually support themed icons, but uses a 
hardcoded list of icons in the Pixel Launcher. There are some mods available to add more icons to
this list, please see the XDA thread for more details.

## Why can I not edit the labels of app shortcuts?

This is a restriction in the Pixel Launcher, and cannot be bypassed. App shortcut labels are reloaded
with the launcher, and therefore changes do not persist.

## Can I replace Clock and Calendar icons?

Clock and Calendar icons can be replaced with a static icon, the same way as other apps.

Until they are replaced, they are still drawn live from the Clock and Calendar apps. After
replacement, the hands do not move and the date does not change.

After a timezone or date change, Pixel Launcher Mods writes the saved icon back.

## Can replaced icons stay during the open and close animations?

Yes. Pixel Launcher Mods can keep the replaced icon on its home screen spot while those animations play, including cold launches. The module runs in both Pixel Launcher and SystemUI: SystemUI draws the splash screen with the replaced icon, so the original open animation stays unchanged while showing the custom icon instead of the app's original one.

This uses the same installed app as a Vector module. It is not a separate app. Vector needs to be compatible with LSPosed API 102.

1. Open Tweaks and turn on Animation icons.
2. In Vector, enable Pixel Launcher Mods and make sure its scope includes both the Pixel Launcher and SystemUI (add SystemUI to the scope if it was enabled before this update).
3. Restart SystemUI (or reboot once) and restart the Pixel Launcher so Vector can load the module in both processes.

Later icon changes are picked up without installing anything else. Turn the switch off to go back to the original animation icons.

## Why do not all widgets work in the Search Box replacement option?

This is a restriction of the method used to replace Search Box, it does support some 
features modern widgets use. As a result, some widgets will fail to load or show as blank spaces.

## Can I remove the search box or At a Glance entirely?

Unfortunately not. The space is always shown, regardless of the height of a widget, or the size
of the underlying layout. You can replace the Search Box with Pixel Launcher Mods' Blank Widget,
and hide At a Glance, but the space will remain.

## The widget I am using to replace the Search Box is frozen

This occasionally happens when the connection between the replacement widget and the chosen app 
widget is broken. Rebooting will fix it.



