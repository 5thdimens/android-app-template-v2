package com.template.uikit.theme

import androidx.compose.material.icons.Icons as MaterialIcons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile as MaterialAttachFile
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Warning
// Breeze field glyphs (Stitch screens): extended set, still only reachable
// through this enum — features never import MaterialIcons directly.
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.HistoryEdu
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
// Connectivity / GPS status glyphs (extended set, Connectivity.kt widgets).
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Curated, ui-kit-owned icon set (material-icons-core + extended; the
 * extended artifact is depended on by `:ui-kit` only). Features reference
 * these tokens and never `MaterialIcons.*`; adding an icon is a one-line
 * change here, which keeps every icon decision reviewable in the design
 * system. The underlying [ImageVector] stays `internal` so no raw icon
 * type leaks into feature signatures (only the
 * `androidx.compose.ui` graphics type, never
 * `androidx.compose.material.icons`).
 *
 * Breeze/FieldSync glyphs map: `content_paste`→[Clipboard],
 * `menu_book`→[GuidelinesBook], `sell`→[Tag], `visibility(_off)`→
 * [Visibility]/[VisibilityOff], `photo_camera`→[PhotoCamera],
 * `upload_file`→[UploadFile], `folder_open`→[FolderOpen],
 * `water_drop`→[WaterDrop], `history_edu`→[HistoryEdu],
 * `local_shipping`→[Cart] (core stand-in, retained), `swap_vert`→[SwapVert],
 * `my_location`→[MyLocation], `health_and_safety`→[HealthAndSafety],
 * `cloud_sync`→[CloudSync], `wb_sunny`→[Sunny], `science`→[Science],
 * `schedule`→[Schedule], `download`→[Download], `share`→[Share].
 */
enum class Icons(
    internal val imageVector: ImageVector,
) {
    AccountCircle(MaterialIcons.Filled.AccountCircle),
    Add(MaterialIcons.Filled.Add),
    Back(MaterialIcons.AutoMirrored.Filled.ArrowBack),
    Forward(MaterialIcons.AutoMirrored.Filled.ArrowForward),
    Build(MaterialIcons.Filled.Build),
    Call(MaterialIcons.Filled.Call),
    Check(MaterialIcons.Filled.Check),
    CheckCircle(MaterialIcons.Filled.CheckCircle),
    Clear(MaterialIcons.Filled.Clear),
    Close(MaterialIcons.Filled.Close),
    Copy(MaterialIcons.Filled.ContentCopy),
    Edit(MaterialIcons.Filled.Create),
    Calendar(MaterialIcons.Filled.DateRange),
    Delete(MaterialIcons.Filled.Delete),
    Done(MaterialIcons.Filled.Done),
    Email(MaterialIcons.Filled.Email),
    Error(MaterialIcons.Filled.Error),
    Face(MaterialIcons.Filled.Face),
    Favorite(MaterialIcons.Filled.Favorite),
    FavoriteBorder(MaterialIcons.Filled.FavoriteBorder),
    Home(MaterialIcons.Filled.Home),
    Info(MaterialIcons.Filled.Info),
    ArrowDown(MaterialIcons.Filled.KeyboardArrowDown),
    ArrowLeft(MaterialIcons.AutoMirrored.Filled.KeyboardArrowLeft),
    ArrowRight(MaterialIcons.AutoMirrored.Filled.KeyboardArrowRight),
    ArrowUp(MaterialIcons.Filled.KeyboardArrowUp),
    Location(MaterialIcons.Filled.LocationOn),
    Lock(MaterialIcons.Filled.Lock),
    Menu(MaterialIcons.Filled.Menu),
    MoreVert(MaterialIcons.Filled.MoreVert),
    Notifications(MaterialIcons.Filled.Notifications),
    Person(MaterialIcons.Filled.Person),
    Play(MaterialIcons.Filled.PlayArrow),
    Refresh(MaterialIcons.Filled.Refresh),
    Remove(MaterialIcons.Filled.Remove),
    Search(MaterialIcons.Filled.Search),
    Send(MaterialIcons.AutoMirrored.Filled.Send),
    Settings(MaterialIcons.Filled.Settings),
    Cart(MaterialIcons.Filled.ShoppingCart),
    Star(MaterialIcons.Filled.Star),
    ThumbUp(MaterialIcons.Filled.ThumbUp),
    Warning(MaterialIcons.Filled.Warning),
    // Breeze field set (extended artifact, see type KDoc for the mapping).
    Clipboard(MaterialIcons.Filled.ContentPaste),
    GuidelinesBook(MaterialIcons.AutoMirrored.Filled.MenuBook),
    Tag(MaterialIcons.Filled.Sell),
    Visibility(MaterialIcons.Filled.Visibility),
    VisibilityOff(MaterialIcons.Filled.VisibilityOff),
    PhotoCamera(MaterialIcons.Filled.PhotoCamera),
    UploadFile(MaterialIcons.Filled.UploadFile),
    FolderOpen(MaterialIcons.Filled.FolderOpen),
    WaterDrop(MaterialIcons.Filled.WaterDrop),
    HistoryEdu(MaterialIcons.Filled.HistoryEdu),
    SwapVert(MaterialIcons.Filled.SwapVert),
    MyLocation(MaterialIcons.Filled.MyLocation),
    HealthAndSafety(MaterialIcons.Filled.HealthAndSafety),
    CloudSync(MaterialIcons.Filled.CloudSync),
    Sunny(MaterialIcons.Filled.WbSunny),
    Science(MaterialIcons.Filled.Science),
    Schedule(MaterialIcons.Filled.Schedule),
    Download(MaterialIcons.Filled.Download),
    Share(MaterialIcons.Filled.Share),
    LocalShipping(MaterialIcons.Filled.LocalShipping),
    AutoAwesome(MaterialIcons.Filled.AutoAwesome),
    DeleteSweep(MaterialIcons.Filled.DeleteSweep),
    Logout(MaterialIcons.AutoMirrored.Filled.Logout),
    // Outlined variants used inside form fields / compliance rows (stitch
    // `calendar_today`, `check_circle`, `schedule` are outlined glyphs).
    Wifi(MaterialIcons.Filled.Wifi),
    WifiOff(MaterialIcons.Filled.WifiOff),
    GpsFixed(MaterialIcons.Filled.GpsFixed),
    LocationOff(MaterialIcons.Filled.LocationOff),
    CalendarToday(MaterialIcons.Outlined.CalendarToday),
    CheckCircleOutlined(MaterialIcons.Outlined.CheckCircleOutline),
    ScheduleOutlined(MaterialIcons.Outlined.Schedule),
    AttachFile(MaterialIcons.AutoMirrored.Outlined.InsertDriveFile),
    // Paperclip (stitch `attach_file` dropzone header glyph).
    Paperclip(MaterialIcons.Filled.MaterialAttachFile),
    ImagePlaceholder(MaterialIcons.Outlined.Image),
}
