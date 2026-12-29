# Using Concertina on Android

On the welcome screen, choose **Try preview** to explore offline or **Add server** to [connect to Rex](../docs/connections.md). Once connected, open **Workspace → ⋮** to manage servers, set up port forwarding or open **Settings**.

## Navigate Workspace

Tap the four-window button or swipe right with two fingers to open **Workspace**. Expand a server and session to see its tabs. Search by name, program or directory. Tap a tab to return to its last active terminal. If the tab has multiple panes, tap its arrow to see them. With the keyboard hidden, Android Back opens Workspace from the terminal or clears an active search.

On screens at least 840 dp wide, Workspace stays open beside the terminal. Tap the four-window button to hide or show it. If every pane in a split tab has enough room, the panes appear side by side with live output. Tap one to type in it. Opening a split this way takes control of its panes and resizes them to fit. Tablets follow the screen’s rotation. Phones stay upright.

A number on the four-window button counts unread updates from other terminals.

| To | Do this |
| --- | --- |
| Inspect a terminal | Tap the tab name or path in the terminal header. **Overview** shows activity, the working directory and input control. **Terminal** shows the grid and scrollback. **Connection** shows the server and transport. |
| Switch tabs | Swipe horizontally with one finger. At the first or last tab of a session, pull farther to switch sessions on the same server. |
| Start a session | Tap **New session** or **+** beside the server. Leave the name blank to let Rex choose it. |
| Add a tab | Tap **+** in the terminal header to open a shell after the current tab. Tap **+** beside the active session in Workspace to append a shell. Choose **New tab** if the session is empty. On Windows, hold any of these buttons to choose a shell for just that tab. |
| Split a tab | Long-press the tab and choose **New pane**. Once split, the tab also has a **+** button in Workspace. New panes open to the right. To stack them vertically, select **Settings → Display → Split direction → Below**. |
| Switch panes | Tap the pane counter in the header, select a pane in the overview map or tap a pane in Workspace. |
| Rename, close or reorder | Long-press a session, tab or pane. Floating panes also offer **Minimize** or **Dock pane** when available. This works in every connected session without opening it. Reordering and pane layout need the active session. Closing a tab ends its programs. In the active session, supported servers offer **Undo** for individual pane closes only. |
| Move a running tab | Long-press a tab in any session, choose **Move to session…**, select another session on the same server, choose the destination position and tap **Move**. Concertina follows the active tab and leaves other tabs running in the background. |
| Reorder servers | Open **Workspace → ⋮ → Servers → Reorder**. |

To reorder items, drag a grip or tap it for **Move up** and **Move down**. Moves save immediately. Tap **Done** to finish. Server and session order stays on this device. Moving tabs or panes changes the active Rex session for other clients too.

### Choose a pane type and host

When Rex offers additional pane types or hosts, choose **New session** or **New pane** in Workspace. The terminal menu also offers **New pane…**. Pick **Run on** to choose a machine from the server’s host list. A split defaults to its anchor’s host. A host can decline a type it doesn’t have.

To browse a shell’s working directory, open [**⋮ → Files**](#browse-remote-files). Concertina can reopen file-browser panes already in a Rex session. Creating new file-browser panes is disabled.

Panes that supply a terminal UI work with the same keyboard and touch controls as a shell. **Pane actions** lists available creator actions. Review the action before running it. A pane that’s starting, unavailable or unsupported keeps its place. **Refresh pane** checks its status again. **Update pending** means a new plugin version will start when the plugin restarts. Restarting affects everyone and is only available when Rex recognizes a local connection.

Rex API 45–47 can omit a pane’s host. New tabs on those versions start on the session server without inheriting a directory. Splitting a pane asks you to confirm the session server. Update to API 48 or later to restore host-aware Files, attachments, localhost links and port detection.

## Control a terminal

Opening a live terminal requests control and resizes the shared terminal to fit your screen. Use **⋮ → Release control** to watch or **⋮ → Take control** to type again. During [connection recovery](../docs/connection-recovery.md), input pauses and Workspace stays available. Check the terminal before repeating unconfirmed input.

The terminal supports scrollback, text selection, links and Kitty graphics. Tap an inline Codex image to inspect it without downloading a file. History loads incrementally. Each terminal has 32 MiB for Kitty images.

Explicit command and output copies support up to 1 MiB of UTF-8 text. Remote clipboard writes still require permission and are limited to 256 KiB. Concertina shares large text clips as read-only text URIs for up to an hour while the app process is alive. Some apps only paste plain inline text.

- **Write.** For a longer prompt, tap the pencil on the toolbar to open the prompt editor. It has suggestions, autocorrect and attachments. The paper plane places the text in the terminal and presses Enter. The text cursor beside it leaves out the Enter. Touch and hold any button to see its name. Each pane keeps its own draft when you close the editor, and the pencil stays highlighted until you send it.
- **Share.** Share text, images or files from another app to Concertina, then pick a terminal. They wait in its prompt editor until you send them.
- **Select and find.** Drag a selection handle past the top or bottom edge to keep scrolling. **⋮ → Find** searches the scrollback. Full-screen programs keep their own history, so only their visible screen can be selected or searched.
- **Text size.** Pinch the terminal, or set it in **Settings → Display**.
- **Keyboard.** Hold and slide the arrow joystick. Hold **Shift**, **Alt** or **Ctrl** with another finger for modified arrows. Tap **Fn** to browse keys or hold it and slide to a button.
- **Shortcuts.** In **Settings → Keyboard**, edit the toolbar, Ctrl shortcuts and macros. Every toolbar button can be moved or removed, including the prompt editor, **Fn** and the keyboard button. At the end of a row that is too wide, those three stay in place while the other keys scroll. To customize **Fn**, open **Fn menu**, select or add a section and tap **Choose buttons**. Drag grips to reorder buttons or sections.
- **Voice typing.** By default, Concertina asks the keyboard to suppress suggestions and personalized learning. Enabling **Settings → Keyboard → Terminal voice typing** lets the keyboard apply its usual learning settings to terminal input.
- **Display.** In **Settings → Display → Appearance**, choose **System**, **Light** or **Dark**. Light and dark palettes are saved separately.
- **Alerts.** With a server connected, enable **Settings → Background alerts → Notify about task updates** for completions and requests for attention. Allow notifications when prompted. Concertina shows a monitoring notification while alerts are on. Monitoring scans sessions in batches and tracks up to 2,048 panes. A timeout or too many panes or status records can leave results incomplete.

## Activity and alerts

Open **Workspace → Activity** to see program reports across connected servers. Tasks that need you come first, whichever server they are on. Show **All** or **Unread**, or search by server, task, program, message or location. Workspace reopens on the tab you last used, **Sessions** or **Activity**. Child tasks stay with the pane that reported them. **Needs you** means the program reported a blocked task. A report alone cannot accept a reply.

Tap a report or an alert to open its terminal directly. This requests control and can resize the terminal on another device. To check status without switching panes, stay in Activity. Updates are marked as read when their pane is visible.

## Answer a Rex prompt

When an action asks a question, tap **Review** or find it under **Workspace → Activity → Live requests**. Check the server and action name before replying. Enter text, pick one item or select several. Filtering keeps your selections, including hidden rows. If the action allows a custom answer, tap **Use typed text** to send exactly what you typed.

**Later** and the close button leave the request available. Drafts stay in memory while that connection is active. **Cancel prompt** asks for confirmation because it cancels the question on every device. The question closes if another client answers, it expires or the connection ends.

## Open a link or file from a program

A program running on Rex can call `rex open` or use `rex-open` as its browser. Tap **Review** on the request while Concertina is open. Check the server, host, requesting client and destination. The caller usually waits ten seconds. **Decline** returns a refusal. An expired request disappears.

- **Web links** open in your browser after you confirm. **Show full link** reveals the path, query and fragment. Sign-in links can contain private values.
- **Remote files** open through the originating terminal’s file reader. Concertina previews a temporary copy using your [file settings](#file-previews). Check for the JavaScript warning before previewing HTML. A `file:` URL never opens a local Android file.
- **Localhost links** get a temporary phone port that reaches the service on the original Rex host for up to 30 minutes.
- **Sign-ins** reserve the exact phone port shown before opening the browser. If the port is busy, free it and ask the program to open the link again. A callback closes after a request and reply or after five minutes. Check the program on Rex to confirm that sign-in worked.

Other apps on the phone can reach open ports. Use **Port forwarding → Stop** to end a temporary listener early. Temporary listeners never become saved forwards. Opening a remote file or creating either type of listener requires a live source pane.

## Browse remote files

Choose **⋮ → Files** in a connected terminal to open its working directory. Tap a folder to open it or a file to preview it. Tap a breadcrumb to move up. The **⋮** menu can return to the terminal folder, jump to the server’s home folder, or show hidden files. The filter matches the start of a name, ignoring case. Use a longer prefix if Rex returns only part of a large directory.

- Tap the sort button beside the filter to order by name or by last modified time. Folders stay above files, and the choice applies to every folder. Rex listings have no dates, so a date order also runs a short, hidden `stat` command (PowerShell on Windows) in a detached block on the pane’s host.
- Tap the star to add the current folder to your favorites or open one. Each server keeps its own favorites, and so does each host connected through it.
- Swipe left or right on a picture or video to open the next or previous one in the folder. The order matches the list, including its sort and filter. Use the timeline to scrub a video opened this way.
- Long-press a file or folder, or choose **⋮ → Select to download**. Tap any other items you want, then tap **Download**. For folders or multiple items, pick a destination folder on the device. Concertina skips symbolic links inside downloaded folders.
- Tap the up arrow to upload files or a folder into the directory on screen. Check the server and path before confirming. Rex merges matching folders and replaces matching files. This leaves the terminal input untouched.

Browsing requires Rex’s `terminal.list_dir` method. Uploads from Files and multi-item or folder downloads require the Rex filesystem block. Concertina stages these transfers as archives. The selection must fit the available temporary storage and a device-dependent memory budget for file names and folder metadata. Downloads of folders or groups with `*`, `?` or `[` in their paths are blocked because Rex can interpret them as patterns.

Files can run two archive uploads and two archive downloads concurrently, each with separate progress and cancellation. Choose separate destination folders for concurrent jobs. One individual download and one ordered terminal attachment batch can also run alongside them.

Concertina has no fixed maximum file size for uploads or downloads. Rex and the selected storage provider may set their own limits. Concertina streams single files directly into new, seekable documents. Previews, archives and replacements use private temporary storage and budget for 64 MiB of free space. When saving a staged download on the same device, allow space for both the temporary file and the saved copy.

## File previews

Tap a highlighted path to preview the file from the terminal’s server. Long-press it and choose **Save as…** to keep a copy. **File details → Copy path** copies the remote path. If a preview is unavailable, try **View as text** when offered.

Previews use private temporary storage. Canceling removes the partial download.

**WSL (Admin)** and **Windows PowerShell (Admin)** require [Sudo for Windows](https://learn.microsoft.com/windows/sudo) in Inline mode on Windows 11 24H2 or later. Approve the Windows prompt on the host. A background Rex service without access to the desktop may be unable to show it. WSL keeps its usual Linux user. To use either shell for every new terminal, change **Default shell** in the server editor.

For a Windows server using WSL, set **WSL distribution for file links** in the server editor if you use a distribution other than Debian. Paths such as `/mnt/c/work` map to the corresponding Windows drive.

**HTML previews run embedded JavaScript by default.** Open only trusted files or disable **Settings → File handling → Run JavaScript**.

- **Text, code and logs.** Search or jump to a line. Tap two line numbers to select a range and copy its text or link. Copy up to 4,194,304 UTF-16 code units at a time. Paths ending in `:42` or `#L42-L48` open at that location. Files of 2 GiB or more and lines over 4 MiB may result in a partial preview.
- **HTML, Markdown and SVG.** Previews run offline. Embed assets in HTML. Use **File details → Reload page** to restart a page. Truncated documents open as source. If Markdown is too complex to render within the device memory budget, choose **View source**.
- **Images.** Pinch or double-tap to zoom. When the whole image fits on screen, swipe up or down to dismiss it.
- **Video and audio.** Playback starts paused. Drag the timeline or change speed. Double-tap either side of a video to skip ten seconds. Available codecs and tracks depend on the device and file.
- **PDF.** Pinch to zoom, swipe between pages or tap the page count to jump. Text search requires Android 15 or later and a text layer. Search scans all pages and loads highlights on demand.
- **JSON, CSV and TSV.** Search JSON keys and values or copy a value’s path. Filter and sort tables and choose whether the first row contains headers. Wide tables show up to 32 columns at a time. Use the arrows or tap the range to jump to a column.
- **Office documents.** Read Word documents and PowerPoint slides in a simplified layout. Excel shows stored results. The viewer supports DOCX, PPTX, XLSX and their macro-enabled variants. It never runs macros or evaluates formulas.
- **ZIP.** Browse up to 5,000 files and preview one entry at a time if it fits in temporary storage. Nested archives are unsupported. Large Office documents may open as ZIP files.

**Settings → File handling** controls viewer defaults. Use **Open as source** for HTML, Markdown, SVG, JSON, CSV or TSV. Line links always open as source. **Aa** saves separate sizes for reading and for code and logs. Both start at 12. PowerPoint uses the reading size plus two, up to 26. **Reset file settings** restores all defaults.

## Upload files and images

While you control a terminal, choose **⋮ → Attach file** or **⋮ → Attach image**. You can also paste an image or send one from a supported keyboard.

Terminal attachments require nonempty files and Rex API revision 11 or later. Concertina reads regular files directly and stages other sources one at a time. It sends files in order and Rex inserts each path into the original terminal. If confirmation is lost, check that terminal before uploading again.

## Forward a port

Connect to a server with a session and Rex API revision 14 or later. Tap a localhost link in the terminal and confirm with **Open port**. The link opens in your browser as soon as the forward is ready. If the forward is already active, the link opens immediately.

Open **Port forwarding** from the terminal menu or **Workspace → ⋮**. On supported servers, **Detected in this terminal** lists TCP services running in the selected terminal. Rex sends updates while the list is open. Tap refresh to check again. Choose a service, review the server and port, then tap **Forward → Open port**. For a web service, tap **Open** once the forward is running.

For a hosted pane, Files, attachments, detected ports and localhost links follow the pane to its Rex host. **Run forward on** chooses the machine for a manual forward. The saved entry keeps this host even if you switch panes. If that host disappears, the entry stays unavailable until the host returns.

To forward a port manually, open **Workspace → ⋮ → Port forwarding → +** and enter the remote port. Under **Advanced**, set the phone port to `0` to use any available port. Leaving it blank requests the same port as the remote service. Confirm with **Open port**.

Up to 64 saved and temporary forwards can run together. They share a connection budget. Other apps on the phone can reach the listener. Use services with their own authentication. Forwarding can continue in the background, so tap **Stop** in **Port forwarding** when finished.
