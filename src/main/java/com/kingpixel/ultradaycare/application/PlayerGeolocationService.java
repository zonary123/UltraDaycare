package com.kingpixel.ultradaycare.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.kingpixel.cobbleutils.util.async.AsyncContext;
import com.kingpixel.cobbleutils.util.async.UtilsAsync;
import com.kingpixel.ultradaycare.UltraDaycare;
import com.kingpixel.ultradaycare.UltraDaycare.UserInfo;
import com.kingpixel.ultradaycare.database.DatabaseClient;
import com.kingpixel.ultradaycare.models.User;
import net.minecraft.server.network.ServerPlayerEntity;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Resolves optional player country metadata asynchronously on an isolated thread pool
 * so external HTTP latency never blocks profile loading or shared CobbleUtils I/O threads.
 */
public final class PlayerGeolocationService {
  private static final String API_URL_IP = "https://ipwho.is/";
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration REQUEST_TIMEOUT = Duration.ofMillis(2500);
  private static final long TASK_TIMEOUT_SECONDS = 5L;

  private static final AsyncContext GEO_ASYNC = UtilsAsync.createContext(
    UltraDaycare.MOD_ID + "-geo",
    "UltraDaycare-Geo",
    1,
    2
  );

  private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
    .connectTimeout(CONNECT_TIMEOUT)
    .followRedirects(HttpClient.Redirect.NORMAL)
    .build();

  private static final Cache<String, UserInfo> IP_COUNTRY_CACHE = Caffeine.newBuilder()
    .maximumSize(1000)
    .expireAfterWrite(6, TimeUnit.HOURS)
    .build();

  private PlayerGeolocationService() {
  }

  /**
   * Applies cached country immediately when available, or schedules a background lookup
   * for public IPs without blocking the caller.
   *
   * @return true if the user's country was updated immediately from cache.
   */
  public static boolean applyOrResolveCountry(ServerPlayerEntity player, User loadedUser) {
    if (loadedUser.getCountry() != null) {
      return false;
    }

    String cleanIp = normalizeIp(player.getIp());
    if (cleanIp == null) {
      return false;
    }

    UserInfo cached = IP_COUNTRY_CACHE.getIfPresent(cleanIp);
    if (cached != null) {
      loadedUser.setCountry(cached.country());
      return true;
    }

    if (isPublicIp(cleanIp)) {
      resolveCountryAsync(player.getUuid(), player.getName().getString(), cleanIp);
    }
    return false;
  }

  private static void resolveCountryAsync(UUID playerUuid, String playerName, String cleanIp) {
    GEO_ASYNC.supply(() -> fetchCountryInfo(cleanIp, playerName), TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      .whenComplete((info, error) -> {
        if (error != null || info == null) {
          return;
        }
        IP_COUNTRY_CACHE.put(cleanIp, info);
        User activeUser = DatabaseClient.USERS.getIfPresent(playerUuid);
        if (activeUser != null && activeUser.getCountry() == null) {
          activeUser.setCountry(info.country());
          activeUser.markDirty();
          activeUser.save();
        }
      });
  }

  private static String normalizeIp(String rawIp) {
    if (rawIp == null || rawIp.isBlank()) {
      return null;
    }
    String ip = rawIp.trim();
    if (ip.startsWith("/")) {
      ip = ip.substring(1);
    }
    if (ip.startsWith("[")) {
      int closing = ip.indexOf(']');
      if (closing > 1) {
        ip = ip.substring(1, closing);
      }
    } else {
      int firstColon = ip.indexOf(':');
      int lastColon = ip.lastIndexOf(':');
      if (firstColon > 0 && firstColon == lastColon) {
        ip = ip.substring(0, firstColon);
      }
    }
    int zoneIndex = ip.indexOf('%');
    if (zoneIndex > 0) {
      ip = ip.substring(0, zoneIndex);
    }
    return ip.isBlank() ? null : ip;
  }

  private static boolean isPublicIp(String ip) {
    try {
      InetAddress addr = InetAddress.getByName(ip);
      if (addr.isAnyLocalAddress()
        || addr.isLoopbackAddress()
        || addr.isLinkLocalAddress()
        || addr.isSiteLocalAddress()
        || addr.isMulticastAddress()) {
        return false;
      }
      byte[] bytes = addr.getAddress();
      if (bytes.length == 4) {
        int b0 = bytes[0] & 0xFF;
        int b1 = bytes[1] & 0xFF;
        if (b0 == 100 && b1 >= 64 && b1 <= 127) {
          return false;
        }
      } else if (bytes.length == 16) {
        int b0 = bytes[0] & 0xFF;
        if ((b0 & 0xFE) == 0xFC) {
          return false;
        }
      }
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  private static UserInfo fetchCountryInfo(String cleanIp, String playerName) {
    try {
      String encodedIp = URLEncoder.encode(cleanIp, StandardCharsets.UTF_8);
      HttpRequest request = HttpRequest.newBuilder()
        .uri(URI.create(API_URL_IP + encodedIp))
        .timeout(REQUEST_TIMEOUT)
        .GET()
        .build();

      HttpResponse<String> response = HTTP_CLIENT.send(
        request,
        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
      );
      if (response.statusCode() != 200) {
        return null;
      }

      JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
      if (json.has("success") && !json.get("success").getAsBoolean()) {
        return null;
      }
      if (json.has("country") && !json.get("country").isJsonNull()) {
        String country = json.get("country").getAsString();
        String countryCode = json.has("country_code") && !json.get("country_code").isJsonNull()
          ? json.get("country_code").getAsString()
          : "";
        String language = switch (countryCode) {
          case "AR", "ES" -> "es";
          case "US", "GB", "AU" -> "en";
          default -> "en";
        };
        return new UserInfo(country, countryCode, language);
      }
    } catch (Exception e) {
      if (UltraDaycare.config.isDebug()) {
        UltraDaycare.LOGGER.error("Error fetching country for player {}: {}", playerName, e.getMessage(), e);
      }
    }
    return null;
  }
}
