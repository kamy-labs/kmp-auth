# kmp-auth

A Kotlin Multiplatform library that signs users in and keeps their session on Android and iOS. Built on
[kmp-network](https://github.com/kamy-labs/kmp-network).

- Guest login, logout and account deletion
- Tokens kept in secure storage: Android Keystore and iOS Keychain
- An `ApiClient` for your other APIs that sends the access token and refreshes it when needed

Google, Facebook and Apple login and account linking are planned, but not available yet.

## Is it right for your backend?

This library works only with a backend that has these endpoints, with the same request and response formats:

| Endpoint | Used for |
|---|---|
| `GET /auth/v1/providers` | The allowed ways to sign in |
| `POST /auth/v1/challenge` | Starting a login |
| `POST /auth/v1/login` | Login |
| `POST /auth/v1/refresh` | New tokens |
| `POST /auth/v1/logout` | Logout |
| `DELETE /auth/v1/account` | Account deletion |

For any other backend, use [kmp-network](https://github.com/kamy-labs/kmp-network) with your own `TokenStore` and
`TokenRefresher`.

## Requirements

| | |
|---|---|
| Android | 8.0 (`minSdk 26`) or later |
| iOS | `iosArm64`, `iosSimulatorArm64` (no Intel simulator) |
| Kotlin | 2.5.0 |
| Android Gradle Plugin | 9.3.1 |

Desktop and web are not supported. The library has no UI and doesn't depend on Compose.

It is compiled as part of your app's build, so keep your Kotlin and Android Gradle Plugin versions in line with these.

## Add it to your app

There is no Maven release yet, so add the source as Git submodules. Both must be in the same folder, because `kmp-auth`
looks for `../kmp-network`:

```shell
git submodule add git@github.com:kamy-labs/kmp-network.git modules/kmp-network
git submodule add git@github.com:kamy-labs/kmp-auth.git modules/kmp-auth
```

`settings.gradle.kts`:

```kotlin
includeBuild("modules/kmp-network")
includeBuild("modules/kmp-auth")
```

`build.gradle.kts` of your shared module:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("com.tk.auth:auth") // includes kmp-network
        }
    }
}
```

## Set it up

Create the `AuthManager` once, when the app starts.

`commonMain`:

```kotlin
lateinit var authManager: AuthManager
    private set

internal fun startAuth(platformContext: PlatformContext, clientInfo: ClientInfo) {
    authManager = AuthModule.create(
        authConfig {
            baseUrl = "https://api.example.com"
            this.clientInfo = clientInfo
        },
        platformContext,
    )
}
```

`androidMain`, called from `Application.onCreate`:

```kotlin
fun startAuth(context: Context) {
    startAuth(PlatformContext(context), ClientInfo(platform = "android", appVersion = "1.0.0"))
}
```

Remember to register your `Application` class in `AndroidManifest.xml` with `android:name`.

`iosMain`:

```kotlin
fun MainViewController(): UIViewController {
    startAuth(PlatformContext(), ClientInfo(platform = "ios", appVersion = "1.0.0"))
    return ComposeUIViewController { App() }
}
```

The server may accept only versions with three parts. With `1.0` instead of `1.0.0`, the login can fail with
`AUTH_VALIDATION_FAILED`.

`AuthModule.create` returns the same manager when it is called again with the same `baseUrl`, and ignores the new config.

## Use it

### Show the right screen

```kotlin
@Composable
fun App() {
    val state by authManager.authState.collectAsState()
    when (val current = state) {
        AuthState.Loading -> Text("Loading") // the saved session is being read
        AuthState.SignedOut -> LoginScreen()
        is AuthState.SignedIn -> Text("Welcome ${current.account.accountId}")
    }
}
```

### Sign in

```kotlin
@Composable
fun LoginScreen() {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }

    Column {
        Button(
            onClick = {
                scope.launch {
                    when (val result = authManager.login(LoginMethod.Guest)) {
                        is AuthResult.Success -> Unit // authState changes by itself
                        is AuthResult.Failure -> message = "Login failed: ${result.error}"
                    }
                }
            },
        ) { Text("Continue as guest") }
        Text(message)
    }
}
```

A guest account belongs to this installation of the app. A later guest login on the same installation sends the same
device ID and secret, unless the account was deleted.

### Call your own APIs

```kotlin
suspend fun loadOrders() = authManager.apiClient.get<List<String>>("/orders")
```

The access token is sent and refreshed for you. See the
[kmp-network README](https://github.com/kamy-labs/kmp-network#readme) for calls, errors, groups and retries.

Use this client only for your own `baseUrl`. For another server, create a separate `ApiClient`.

### Sign out or delete the account

```kotlin
suspend fun signOut() = authManager.logout()
suspend fun deleteAccount() = authManager.deleteAccount()
```

- **`logout`** signs out on this device even if the server can't be reached. The exception is `StorageFailed`: then
  nothing has changed.
- **`deleteAccount`** signs out only if the server has deleted the account. On a failure nothing changes.
- Both first wait up to 10 seconds for running calls marked `finishBeforeLogout`.

### React to the end of a session

```kotlin
suspend fun watchSession() {
    authManager.sessionEvents.collect { event ->
        when (event) {
            SessionEvent.Expired -> println("Please sign in again") // the server ended the session
            SessionEvent.LoggedOut -> println("Signed out") // the user logged out or deleted the account
        }
    }
}
```

Events aren't repeated for late collectors, so use `authState` to choose the screen.

### Other functions

| | |
|---|---|
| `getProviders()` | The ways to sign in that the server allows. Cached only if `providersCacheTtl` is set |
| `deviceId()` | The ID of this installation |
| `accessToken` | For the rare API that can't use `apiClient`. Null when signed out |
| `requestTokenRefresh()` | Gets new tokens now |

## Settings

Only `baseUrl` and `clientInfo` are required.

| In `authConfig { }` | Default | |
|---|---|---|
| `baseUrl` | | Required |
| `clientInfo` | | Required. The platform (`android` or `ios`) and app version, such as `1.0.0` |
| `deviceIdHeaderName` | `X-Device-Id` | Sent with every call. Null leaves it out |
| `challengeExpired` | none | The server's errors for an expired login challenge. A guest login is then tried once more |
| `authErrorRules` | every 401 | Which errors mean the token or session has expired |
| `providersCacheTtl` | zero: no caching | How long the allowed ways to sign in are reused, also after a restart. Empty and failed responses are never cached. If the server can't be reached, the last saved list is used, even an expired one |
| `enableLogging` | `false` | Prints every call, for debug builds. See [how to read the log](https://github.com/kamy-labs/kmp-network#network-log) |
| `defaultHeaders`, `headerProviders`, `retryPolicy`, `retryRules`, `requestTimeoutMs` | | The same as in [kmp-network](https://github.com/kamy-labs/kmp-network#settings) |

Keep API keys out of Git. The [sample app](https://github.com/kamy-labs/kmp-network-sample) reads its key from
`local.properties`.

## Errors

| `AuthError` | What to do |
|---|---|
| `Api` | The server returned an error or couldn't be reached. Look at its `ApiError` |
| `ProviderNotSupported` | The server doesn't allow this way to sign in |
| `ChallengeExpired` | Ask the user to start the login again |
| `StorageFailed` | Secure storage can't be used right now. Try again later |

The other `AuthError` values are for login methods that aren't available yet.

## Android backup

The saved values are encrypted with a key that never leaves the device, so a backup of them is useless on another
device. If your app allows backups, leave it out.

If your app has no other DataStore files, or doesn't need them in a backup, exclude the whole folder with
`path="datastore"`. Do this too if your server's address must stay private, because the file name contains it.

To exclude only this file, use its name. It comes from your `baseUrl`, in lower case, with `_` in place
of each run of other characters. For `https://api.example.com`:

`res/xml/data_extraction_rules.xml` (Android 12 and later):

```xml
<data-extraction-rules>
    <cloud-backup>
        <exclude domain="file" path="datastore/com.tk.auth.https_api_example_com.preferences_pb" />
    </cloud-backup>
    <device-transfer>
        <exclude domain="file" path="datastore/com.tk.auth.https_api_example_com.preferences_pb" />
    </device-transfer>
</data-extraction-rules>
```

`res/xml/backup_rules.xml` (Android 11 and earlier):

```xml
<full-backup-content>
    <exclude domain="file" path="datastore/com.tk.auth.https_api_example_com.preferences_pb" />
</full-backup-content>
```

`AndroidManifest.xml`:

```xml
<application
    android:dataExtractionRules="@xml/data_extraction_rules"
    android:fullBackupContent="@xml/backup_rules">
```

On iOS, nothing needs to be set up.

## Run the tests

`kmp-network` must be in the folder next to this one.

```shell
./gradlew :auth:testAndroidHostTest
```
