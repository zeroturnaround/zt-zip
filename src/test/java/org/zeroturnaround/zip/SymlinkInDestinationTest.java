package org.zeroturnaround.zip;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeNoException;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Symbolic links that already exist in the output directory must not lead writes out of it
 * (GHSA-66m8-x636-9fvr).
 */
public class SymlinkInDestinationTest {

  private static final byte[] ORIGINAL = "original".getBytes();

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private Path output;
  private Path outside;
  private Path victim;

  @Before
  public void setUp() throws IOException {
    output = folder.newFolder("output").toPath();
    outside = folder.newFolder("outside").toPath();
    victim = Files.write(outside.resolve("victim.txt"), ORIGINAL);
  }

  private interface Extraction {
    void run(File zip, File output) throws IOException;
  }

  private static final Extraction[] EXTRACTIONS = {
      new Extraction() {
        public void run(File zip, File output) {
          ZipUtil.unpack(zip, output);
        }
      },
      new Extraction() {
        public void run(File zip, File output) throws IOException {
          ZipUtil.unpack(new ByteArrayInputStream(Files.readAllBytes(zip.toPath())), output);
        }
      },
      new Extraction() {
        public void run(File zip, File output) {
          Zips.get(zip).unpack().destination(output).process();
        }
      },
      new Extraction() {
        public void run(File zip, File output) {
          ZipUtil.iterate(zip, new ZipUtil.BackslashUnpacker(output));
        }
      }
  };

  @Test
  public void rejectsFileBelowDirectoryLink() throws IOException {
    link("link", outside);
    assertRejected("link/victim.txt");
    assertRejected("link/new.txt");
    assertRejected("link/a/b/new.txt");
  }

  @Test
  public void rejectsFileLink() throws IOException {
    link("file-link", victim);
    assertRejected("file-link");
  }

  @Test
  public void rejectsDanglingLink() throws IOException {
    link("dangling", outside.resolve("created.txt"));
    Files.createDirectory(output.resolve("x"));
    assertRejected("dangling");
    assertRejected("x/../dangling");
    assertRejected("missing/../dangling");
  }

  @Test
  public void rejectsNestedLink() throws IOException {
    Files.createDirectories(output.resolve("a/b"));
    link("a/b/link", outside);
    assertRejected("a/b/link/victim.txt");
    assertRejected("missing/../a/b/link/victim.txt");
  }

  @Test
  public void rejectsBackslashEntryThroughLink() throws IOException {
    link("link", outside);
    File zip = zip("link\\victim.txt", -1);
    assertRejected(EXTRACTIONS[3], zip, "link\\victim.txt");
  }

  @Test
  public void unwrapRejectsLinkBelowRoot() throws IOException {
    link("link", outside);
    File zip = zip("root/link/victim.txt", -1);
    try {
      ZipUtil.unwrap(zip, output.toFile());
      fail("Expected MaliciousZipException");
    }
    catch (MaliciousZipException expected) {
      assertOutsideUntouched();
    }
  }

  @Test
  public void doesNotChangePermissionsThroughLinks() throws IOException {
    assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
    link("link", outside);
    link("file-link", victim);
    Set<PosixFilePermission> directoryPermissions = permissions(outside, "rwx------");
    Set<PosixFilePermission> filePermissions = permissions(victim, "rw-------");

    assertRejected(EXTRACTIONS[0], zip("link/", 040777), "link/");
    assertRejected(EXTRACTIONS[0], zip("file-link", 0100777), "file-link");

    assertEquals(directoryPermissions, Files.getPosixFilePermissions(outside));
    assertEquals(filePermissions, Files.getPosixFilePermissions(victim));
  }

  @Test
  public void doesNotChangeOutputDirectoryPermissionsThroughLink() throws IOException {
    assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
    link("self", Paths.get("."));
    Set<PosixFilePermission> expected = permissions(output, "rwx------");

    ZipUtil.unpack(zip("self/", 040777), output.toFile());

    assertEquals(expected, Files.getPosixFilePermissions(output));
  }

  @Test
  public void followsLinksThatStayInside() throws IOException {
    Path real = Files.createDirectory(output.resolve("real"));
    link("relative", Paths.get("real"));
    link("absolute", real.toAbsolutePath());

    for (Extraction extraction : EXTRACTIONS) {
      assertExtracted(extraction, "relative/one.txt", output, real.resolve("one.txt"));
      assertExtracted(extraction, "absolute/two.txt", output, real.resolve("two.txt"));
    }
  }

  @Test
  public void allowsOutputDirectoryThatIsALink() throws IOException {
    Path alias = folder.getRoot().toPath().resolve("alias");
    createLink(alias, output.toAbsolutePath());
    Files.createDirectory(output.resolve("real"));
    link("inner", Paths.get("real"));

    for (Extraction extraction : EXTRACTIONS) {
      assertExtracted(extraction, "sub/file.txt", alias, output.resolve("sub/file.txt"));
      assertExtracted(extraction, "inner/file.txt", alias, output.resolve("real/file.txt"));
    }
  }

  @Test
  public void rejectsDanglingLinkBelowAliasedOutputDirectory() throws IOException {
    Path alias = folder.getRoot().toPath().resolve("alias");
    createLink(alias, output.toAbsolutePath());
    link("dangling", outside.resolve("created.txt"));

    assertRejected(EXTRACTIONS[0], zip("../output/dangling", -1), alias, "../output/dangling");
  }

  /* Later entries rely on what was learned from earlier ones. */
  @Test
  public void rejectsLinkAfterOtherEntries() throws IOException {
    Files.createDirectory(output.resolve("real"));
    link("in", Paths.get("real"));
    link("link", outside);
    File zip = zip(new String[] { "new/a.txt", "new/b.txt", "real/a.txt", "in/b.txt", "new/../link/c.txt" }, -1);

    for (Extraction extraction : EXTRACTIONS) {
      assertRejected(extraction, zip, output, "new/../link/c.txt");
    }
  }

  @Test
  public void unwrapFollowsLinksThatStayInside() throws IOException {
    Path real = Files.createDirectory(output.resolve("real"));
    link("inner", Paths.get("real"));

    ZipUtil.unwrap(zip("root/inner/file.txt", -1), output.toFile());

    assertArrayEquals("payload".getBytes(), Files.readAllBytes(real.resolve("file.txt")));
  }

  @Test
  public void allowsDotDotWhenOutputDirectoryDoesNotExistYet() throws IOException {
    File missing = new File(folder.getRoot(), "missing");

    ZipUtil.unpack(zip("../missing/file.txt", -1), missing);

    assertArrayEquals("payload".getBytes(), Files.readAllBytes(missing.toPath().resolve("file.txt")));
  }

  @Test
  public void doesNotLeaveMissingOutputDirectoryThroughLinkBesideIt() throws IOException {
    Path elsewhere = Files.createDirectories(outside.resolve("dir"));
    Path lookalike = Files.createDirectory(outside.resolve("missing"));
    createLink(folder.getRoot().toPath().resolve("sibling"), elsewhere.toAbsolutePath());
    File missing = new File(folder.getRoot(), "missing");

    ZipUtil.unpack(zip("../sibling/../missing/file.txt", -1), missing);

    assertArrayEquals("files outside the output directory", new String[0], lookalike.toFile().list());
    assertArrayEquals("payload".getBytes(), Files.readAllBytes(missing.toPath().resolve("file.txt")));
  }

  @Test(expected = ZipException.class)
  public void reportsInvalidNameAsZipException() throws IOException {
    ZipUtil.unpack(zip("a\u0000b.txt", -1), output.toFile());
  }

  @Test
  public void rejectsWindowsJunction() throws Exception {
    assumeTrue(File.separatorChar == '\\');
    Process mklink = new ProcessBuilder("cmd", "/c", "mklink", "/J", output.resolve("junction").toString(),
        outside.toString()).start();
    assertEquals("mklink exit code", 0, mklink.waitFor());

    assertRejected("junction/victim.txt");
  }

  private void assertRejected(String entryName) throws IOException {
    File zip = zip(entryName, -1);
    for (Extraction extraction : EXTRACTIONS) {
      assertRejected(extraction, zip, entryName);
    }
  }

  private void assertExtracted(Extraction extraction, String entryName, Path destination, Path expected)
      throws IOException {
    Files.deleteIfExists(expected);
    extraction.run(zip(entryName, -1), destination.toFile());
    assertArrayEquals(entryName, "payload".getBytes(), Files.readAllBytes(expected));
  }

  private void assertRejected(Extraction extraction, File zip, String entryName) throws IOException {
    assertRejected(extraction, zip, output, entryName);
  }

  private void assertRejected(Extraction extraction, File zip, Path destination, String entryName)
      throws IOException {
    try {
      extraction.run(zip, destination.toFile());
      fail("Expected MaliciousZipException for " + entryName);
    }
    catch (MaliciousZipException expected) {
      assertOutsideUntouched();
    }
  }

  private void assertOutsideUntouched() throws IOException {
    assertArrayEquals("victim content", ORIGINAL, Files.readAllBytes(victim));
    assertArrayEquals("files outside the output directory", new String[] { "victim.txt" }, outside.toFile().list());
  }

  private void link(String name, Path target) {
    createLink(output.resolve(name), target);
  }

  private static void createLink(Path link, Path target) {
    try {
      Files.createSymbolicLink(link, target.getNameCount() > 1 ? target.toAbsolutePath() : target);
    }
    catch (IOException e) {
      assumeNoException("Symbolic links cannot be created here", e);
    }
    catch (UnsupportedOperationException e) {
      assumeNoException("Symbolic links are not supported here", e);
    }
  }

  private static Set<PosixFilePermission> permissions(Path path, String permissions) throws IOException {
    Set<PosixFilePermission> result = PosixFilePermissions.fromString(permissions);
    Files.setPosixFilePermissions(path, result);
    return result;
  }

  private File zip(String entryName, int posixMode) throws IOException {
    return zip(new String[] { entryName }, posixMode);
  }

  private File zip(String[] entryNames, int posixMode) throws IOException {
    File zip = folder.newFile();
    ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip));
    try {
      for (String entryName : entryNames) {
        ZipEntry entry = new ZipEntry(entryName);
        if (posixMode >= 0) {
          ZipEntryUtil.setZTFilePermissions(entry, ZTFilePermissionsUtil.fromPosixFileMode(posixMode));
        }
        out.putNextEntry(entry);
        if (!entry.isDirectory()) {
          out.write("payload".getBytes());
        }
        out.closeEntry();
      }
    }
    finally {
      out.close();
    }
    return zip;
  }
}
