package app.nexus.metadata;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Derives title, year, season and episode from a path relative to a library folder
 * (rules: docs/06-media-identification.md §2). Pure and deterministic; covered by a table-driven test.
 */
@Component
public class MediaNameParser {

    /** What the library holds; decides which rules are tried first. */
    public enum Hint { MOVIE, EPISODE, ANIME, ANY }

    private static final Pattern SXE = Pattern.compile(
            "(?i)(?<![a-z0-9])s(\\d{1,2})[ .]?e(\\d{1,4})(?:(?: ?- ?)?e(\\d{1,4})|-(\\d{1,4}))?(?![0-9])");
    private static final Pattern NXN = Pattern.compile("(?<![0-9a-z])(\\d{1,2})x(\\d{2,3})(?![0-9a-z])", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE = Pattern.compile("(?<![0-9])((?:19|20)\\d{2})[ .-](\\d{2})[ .-](\\d{2})(?![0-9])");
    private static final Pattern ANIME = Pattern.compile("^(.+?) - (?:e|ep|episode )?(\\d{1,4})(?:v\\d)?(?: (.*))?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANIME_SEASON = Pattern.compile("(?i)^(.*?)\\s+(?:s(\\d{1,2})|(\\d{1,2})(?:st|nd|rd|th) season|season (\\d{1,2}))$");
    private static final Pattern SEASON_DIR = Pattern.compile("(?i)^(?:season|series|staffel|saison|temporada)[ ._-]*(\\d{1,3})$|^s(\\d{1,3})$");
    private static final Pattern SPECIALS_DIR = Pattern.compile("(?i)^(?:specials?|extras? episodes?|ova|ovas)$");
    private static final Pattern LEADING_EPISODE = Pattern.compile("(?i)^(?:e|ep|episode)?[ ._-]*(\\d{1,3})(?![0-9])(?:[ ._-]+(.*))?$");
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])((?:19|20)\\d{2})(?![0-9])");
    private static final Pattern FOLDER_SEASON = Pattern.compile(
            "(?i)(?<![a-z0-9])(?:s\\d{1,2}(?:\\s*-\\s*s?\\d{1,2})?|seasons?\\s*\\d{1,2}(?:\\s*-\\s*\\d{1,2})?|\\d{1,2}(?:st|nd|rd|th) season)(?![a-z0-9])");
    private static final Pattern LEADING_YEAR =Pattern.compile(
            "^[\\s(\\[{]+((?:19|20)\\d{2})(?:\\s*[-–]\\s*(?:(?:19|20)\\d{2})?)?\\s*[)\\]}]+\\s*");
    private static final Pattern BRACKETS =Pattern.compile("\\[[^\\]]*]");
    private static final Pattern EDITION_TAG = Pattern.compile("(?i)\\{edition-([^}]+)}");
    private static final Pattern EDITION_PHRASE = Pattern.compile(
            "(?i)\\b(director'?s cut|extended (?:cut|edition)|theatrical(?: cut)?|unrated(?: cut)?|final cut|special edition|ultimate edition|imax edition)\\b");
    private static final Pattern JUNK = Pattern.compile("(?i)(?<![a-z0-9])(?:2160p|1080p|1080i|720p|576p|480p|4k|uhd|hdr10\\+?|hdr|dolby ?vision|dv|"
            + "blu-?ray|bdrip|brrip|bdremux|remux|web-?dl|webrip|web|hdtv|hdrip|dvdrip|dvd|x264|x265|h ?\\.?264|h ?\\.?265|hevc|avc|av1|"
            + "xvid|divx|aac(?: ?2 ?0)?|e?ac3|ddp?(?: ?5 ?1)?|dts(?:-?hd)?|truehd|atmos|10 ?bit|8 ?bit|proper|repack|internal|"
            + "multi|subbed|dubbed|complete)(?![a-z0-9])");
    private static final List<String> ARTICLES = List.of("the ", "a ", "an ");

    public ParsedMedia parse(String relativePath, Hint hint) {
        return parse(relativePath, hint, null);
    }

    /**
     * @param rootFolderName name of the library folder itself, used for the season of files that sit directly in it
     *                       (a library folder "Solo Leveling S2" holding "Solo Leveling - 01.mkv")
     */
    public ParsedMedia parse(String relativePath, Hint hint, String rootFolderName) {
        List<String> parts = Arrays.stream(relativePath.split("[\\\\/]+")).filter(p -> !p.isBlank()).toList();
        String fileName = parts.getLast();
        List<String> dirs = parts.subList(0, parts.size() - 1);
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String edition = edition(base);

        if (hint != Hint.MOVIE) {
            ParsedMedia episode = parseEpisode(base, dirs, hint, edition, rootFolderName);
            if (episode != null) {
                return episode;
            }
        }
        return parseMovie(base, dirs, edition);
    }

    // ------------------------------------------------------------------ episodes

    private ParsedMedia parseEpisode(String base, List<String> dirs, Hint hint, String edition, String rootFolderName) {
        String cleaned = clean(base);
        TitleYear showFolder = showFolder(dirs);
        Integer seasonFromDir = dirs.isEmpty() ? null : seasonOf(dirs.getLast());
        // "Solo Leveling S2" / "Show Season 2" (one season, not a range) holding the episodes: their season.
        Integer folderSeason = dirs.isEmpty() ? singleSeason(rootFolderName)
                : seasonFromDir == null ? singleSeason(dirs.getLast()) : null;

        Matcher m = SXE.matcher(cleaned);
        if (m.find()) {
            Integer end = m.group(3) != null ? Integer.valueOf(m.group(3)) : m.group(4) != null ? Integer.valueOf(m.group(4)) : null;
            return episode(showFolder, cleaned.substring(0, m.start()), Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)), end, null, episodeTitle(cleaned.substring(m.end())), null, edition);
        }
        m = NXN.matcher(cleaned);
        if (m.find()) {
            return episode(showFolder, cleaned.substring(0, m.start()), Integer.parseInt(m.group(1)),
                    Integer.parseInt(m.group(2)), null, null, episodeTitle(cleaned.substring(m.end())), null, edition);
        }
        m = DATE.matcher(cleaned);
        if (m.find()) {
            try {
                LocalDate date = LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
                String rest = episodeTitle(cleaned.substring(m.end()));
                return episode(showFolder, cleaned.substring(0, m.start()), date.getYear(),
                        date.getMonthValue() * 100 + date.getDayOfMonth(), null, null,
                        rest != null ? rest : date.toString(), date, edition);
            } catch (DateTimeException ignored) {
                // not a real date: fall through
            }
        }

        if (hint == Hint.ANIME || hint == Hint.EPISODE) {
            String animeName = stripJunkGroups(cleaned);
            m = ANIME.matcher(animeName);
            if (m.find()) {
                String title = m.group(1).strip();
                Integer season = seasonFromDir != null ? seasonFromDir : folderSeason;
                Matcher s = ANIME_SEASON.matcher(title);
                if (s.find()) {
                    title = s.group(1);
                    String num = s.group(2) != null ? s.group(2) : s.group(3) != null ? s.group(3) : s.group(4);
                    season = Integer.valueOf(num);
                }
                int number = Integer.parseInt(m.group(2));
                ParsedMedia parsed = episode(showFolder, title, season != null ? season : 1, number, null,
                        number, episodeTitle(m.group(3)), null, edition);
                return parsed;
            }
        }

        if (seasonFromDir != null) {
            m = LEADING_EPISODE.matcher(stripJunk(cleaned));
            if (m.find()) {
                return episode(showFolder, "", seasonFromDir, Integer.parseInt(m.group(1)), null, null,
                        episodeTitle(m.group(2)), null, edition);
            }
        }

        if (hint == Hint.EPISODE && showFolder != null) {
            // In a TV library but no recognisable numbering: keep it under the show as a special.
            return new ParsedMedia(ParsedMedia.Kind.EPISODE, showFolder.title(), showFolder.year(), 0, null, null, null,
                    titleCase(stripJunk(cleaned)), null, edition);
        }
        return null;
    }

    private ParsedMedia episode(TitleYear showFolder, String showFromFile, int season, int episode, Integer end,
                                Integer absolute, String episodeTitle, LocalDate airDate, String edition) {
        TitleYear fromFile = titleYear(showFromFile);
        TitleYear show = showFolder != null && !showFolder.title().isBlank() ? showFolder : fromFile;
        String title = show == null || show.title().isBlank() ? "Unknown Show" : show.title();
        return new ParsedMedia(ParsedMedia.Kind.EPISODE, title, show == null ? null : show.year(), season, episode,
                end, absolute, episodeTitle, airDate, edition);
    }

    /** The show folder: the parent of a "Season N" folder, or the file's own folder. */
    private TitleYear showFolder(List<String> dirs) {
        if (dirs.isEmpty()) {
            return null;
        }
        String last = dirs.getLast();
        if (seasonOf(last) != null) {
            return dirs.size() >= 2 ? withoutSeason(titleYear(clean(dirs.get(dirs.size() - 2)))) : null;
        }
        return withoutSeason(titleYear(clean(last)));
    }

    /** "Adventure Time S06", "Rick and Morty S01 - S04", "Show Season 2" → the show's name. */
    private static TitleYear withoutSeason(TitleYear folder) {
        Matcher m = FOLDER_SEASON.matcher(folder.title());
        if (m.find() && m.start() > 0) {
            String title = tidy(folder.title().substring(0, m.start()));
            if (!title.isBlank()) {
                return new TitleYear(title, folder.year());
            }
        }
        return folder;
    }

    /** The season a folder name names when it names exactly one: "X S2", "X_S02", "X Season 2", "X 2nd Season". */
    static Integer singleSeason(String name) {
        if (name == null) {
            return null;
        }
        Matcher m = FOLDER_SEASON.matcher(name.replace('_', ' '));
        if (!m.find()) {
            return null;
        }
        String found = m.group();
        if (found.contains("-") || m.find()) {
            return null;
        }
        Matcher digits = Pattern.compile("\\d{1,2}").matcher(found);
        return digits.find() ? Integer.valueOf(digits.group()) : null;
    }

    private static Integer seasonOf(String dir) {
        String d = dir.strip();
        if (SPECIALS_DIR.matcher(d).matches()) {
            return 0;
        }
        Matcher m = SEASON_DIR.matcher(d);
        if (m.matches()) {
            return Integer.valueOf(m.group(1) != null ? m.group(1) : m.group(2));
        }
        return null;
    }

    private static String episodeTitle(String rest) {
        if (rest == null) {
            return null;
        }
        String t = stripJunk(rest.replaceFirst("^[\\s\\-:]+", ""));
        t = t.replaceAll("\\s*\\(\\s*\\)\\s*", " ").strip();
        return t.isEmpty() ? null : t;
    }

    // ------------------------------------------------------------------ movies

    private ParsedMedia parseMovie(String base, List<String> dirs, String edition) {
        TitleYear fromFile = titleYear(clean(EDITION_PHRASE.matcher(base).replaceAll(" ")));
        TitleYear fromFolder = dirs.isEmpty() ? null : titleYear(clean(dirs.getLast()));
        TitleYear chosen = fromFile;
        if (fromFolder != null && fromFolder.year() != null
                && (fromFile.year() == null || fromFile.year().equals(fromFolder.year()))) {
            chosen = fromFolder;
        }
        String title = chosen.title().isBlank() ? titleCase(clean(base)) : chosen.title();
        return new ParsedMedia(ParsedMedia.Kind.MOVIE, title, chosen.year(), null, null, null, null, null, null, edition);
    }

    // ------------------------------------------------------------------ helpers

    private record TitleYear(String title, Integer year) {
    }

    /**
     * Title is everything before the last plausible year (a year at position 0 is part of the title: "2001 ...").
     * A bracketed year (or year range) in front is the year, not the end of the title: "(2019) 7 Seeds",
     * "(2005 - 2008) Ben 10".
     */
    private static TitleYear titleYear(String cleaned) {
        Matcher lead = LEADING_YEAR.matcher(cleaned);
        if (lead.find()) {
            String rest = cleaned.substring(lead.end());
            TitleYear after = titleYear(rest);
            if (!after.title().isBlank()) {
                return new TitleYear(after.title(), after.year() != null ? after.year() : Integer.valueOf(lead.group(1)));
            }
        }
        Matcher m = YEAR.matcher(cleaned);
        int start = -1;
        Integer year = null;
        while (m.find()) {
            if (m.start() > 0) {
                start = m.start();
                year = Integer.valueOf(m.group(1));
            }
        }
        // With a year, everything before it is the title ("Fixture UHD (2022)", "4K Restoration (2019)"): release
        // tokens come after the year. Without one, cut at the first release token.
        String title = start > 0 ? cleaned.substring(0, start) : stripJunk(cleaned);
        return new TitleYear(tidy(title), year);
    }

    /** Removes release-group brackets, edition tags and separators. */
    static String clean(String raw) {
        String s = EDITION_TAG.matcher(raw).replaceAll(" ");
        String unbracketed = BRACKETS.matcher(s).replaceAll(" ");
        // "[ Adventure Time ] [ S01 ] [ Arabic ]": when everything is bracketed, the brackets hold the name.
        s = unbracketed.codePoints().anyMatch(Character::isLetter) ? unbracketed : s.replaceAll("[\\[\\]]", " ");
        s = s.replace('_', ' ');
        // Dots and underscores are word separators in release names, but keep dots inside initialisms (S.H.I.E.L.D).
        s = s.replaceAll("(?<![A-Z])\\.|\\.(?![A-Z]\\b)", " ");
        return s.replaceAll("\\s+", " ").strip();
    }

    /** Cuts at the first release token (resolution, source, codec...). */
    static String stripJunk(String s) {
        Matcher m = JUNK.matcher(s);
        return m.find() ? s.substring(0, m.start()) : s;
    }

    /** Removes parenthesised groups that only contain release tokens, e.g. "(1080p)". */
    private static String stripJunkGroups(String s) {
        return s.replaceAll("\\((?:[^()]*?)\\)", " ").replaceAll("\\s+", " ").strip();
    }

    private static String tidy(String s) {
        return s.replaceAll("[\\s\\-–(\\[.,]+$", "").replaceAll("^[\\s\\-–)\\].,]+", "").replaceAll("\\s+", " ").strip();
    }

    private static String titleCase(String s) {
        return tidy(s);
    }

    private static String edition(String base) {
        Matcher tag = EDITION_TAG.matcher(base);
        if (tag.find()) {
            return tag.group(1).strip();
        }
        Matcher phrase = EDITION_PHRASE.matcher(base.replace('.', ' '));
        if (phrase.find()) {
            String p = phrase.group(1).toLowerCase(Locale.ROOT);
            StringBuilder out = new StringBuilder();
            for (String word : p.split(" ")) {
                out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1)).append(' ');
            }
            return out.toString().strip();
        }
        return null;
    }

    /** Lower-case title without a leading article, used for ordering and duplicate detection. */
    public static String sortTitle(String title) {
        String t = title.toLowerCase(Locale.ROOT).strip();
        for (String article : ARTICLES) {
            if (t.startsWith(article) && t.length() > article.length()) {
                return t.substring(article.length());
            }
        }
        return t;
    }
}
