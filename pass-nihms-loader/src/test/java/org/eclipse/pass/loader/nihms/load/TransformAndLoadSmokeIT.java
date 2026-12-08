package org.eclipse.pass.loader.nihms.load;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.eclipse.pass.support.client.PassClientSelector;
import org.eclipse.pass.support.client.RSQL;
import org.eclipse.pass.support.client.model.CopyStatus;
import org.eclipse.pass.support.client.model.Grant;
import org.eclipse.pass.support.client.model.Publication;
import org.eclipse.pass.support.client.model.RepositoryCopy;
import org.eclipse.pass.support.client.model.Submission;
import org.eclipse.pass.support.client.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Smoke tests loads in some test data from spreadsheets and verifies it all loaded in as expected
 *
 * @author Karen Hanson
 */
public class TransformAndLoadSmokeIT extends NihmsSubmissionEtlITBase {

    @BeforeEach
    public void setup() throws Exception {
        preLoadGrants();
    }

    /**
     * Loads a CSV in the format of the NIHMS institutional monitor download. This test
     * verifies that the data looks as expected after import
     *
     * @throws Exception if an error occurs
     */
    @Test
    public void smokeTestLoadAndTransform() throws Exception {
        PassClientSelector<RepositoryCopy> repoCopySelector = new PassClientSelector<>(RepositoryCopy.class);
        PassClientSelector<Publication> publicationSelector = new PassClientSelector<>(Publication.class);
        PassClientSelector<Submission> submissionSelector = new PassClientSelector<>(Submission.class);

        Path csv = Paths.get(getClass().getResource("/data/nihms_monitor_data.csv").toURI());
        nihmsTransformLoadService.transformAndLoadFile(csv);

        // The file has 29 manuscripts. 24 are loaded, each with a Publication, Submission and RepositoryCopy.
        // Not loaded: one without a PMID, one removed from processing, one that is not submitted to NIHMS yet, one
        // that only has grants that are not in PASS, and one with a status that is not known.
        List<RepositoryCopy> repositoryCopies = passClient.selectObjects(repoCopySelector).getObjects();
        assertEquals(24, repositoryCopies.size());

        List<Publication> publications = passClient.selectObjects(publicationSelector).getObjects();
        assertEquals(24, publications.size());

        List<Submission> submissions = passClient.selectObjects(submissionSelector).getObjects();
        assertEquals(24, submissions.size());

        assertEquals(7, countRepositoryCopies(repositoryCopies, CopyStatus.COMPLETE));
        // waiting on the reviewer for 45 and 200 days
        assertEquals(5, countRepositoryCopies(repositoryCopies, CopyStatus.STALLED));
        assertEquals(0, countRepositoryCopies(repositoryCopies, CopyStatus.REJECTED));
        assertEquals(12, countRepositoryCopies(repositoryCopies, CopyStatus.IN_PROGRESS)
            + countRepositoryCopies(repositoryCopies, CopyStatus.ACCEPTED));
    }

    private static long countRepositoryCopies(List<RepositoryCopy> repositoryCopies, CopyStatus status) {
        return repositoryCopies.stream().filter(rc -> rc.getCopyStatus() == status).count();
    }

    private void preLoadGrants() throws Exception {
        PassClientSelector<Grant> grantSelector = new PassClientSelector<>(Grant.class);

        User user = new User();
        passClient.createObject(user);

        createGrant("P30 DDDDDD", user);
        createGrant("UL1 JJJJJJ", user);
        createGrant("R01 BBBBBB", user);
        createGrant("N01 IIIIII", user);
        createGrant("T32 KKKKKK", user);
        createGrant("P30 KKKKKK", user);
        createGrant("P20 HHHHHH", user);
        createGrant("T32 LLLLLL", user);
        createGrant("R01 YYYYYY", user);
        createGrant("P30 AAAAAA", user);
        createGrant("R01 WWWWWW", user);
        createGrant("R01 FFFFFF", user);
        createGrant("R01 HHHHHH", user);
        createGrant("T32 MMMMMM", user);
        createGrant("F31 CCCCCC", user);
        createGrant("T32 NNNNNN", user);
        createGrant("R01 GGGGGG", user);
        createGrant("T32 NNNNNN", user);
        createGrant("R01 OOOOOO", user);
        createGrant("T32 JJJJJJ", user);
        createGrant("U01 LLLLLL", user);
        createGrant("TL1 OOOOOO", user);
        createGrant("K23 MMMMMM", user);
        createGrant("P30 ZZZZZZ", user);
        createGrant("R01 EEEEEE", user);
        createGrant("P60 EEEEEE", user);
        createGrant("U01 AAAAAA", user);
        createGrant("T32 GGGGGG", user);
        createGrant("T32 PPPPPP", user);
        createGrant("R01 PPPPPP", user);
        createGrant("R01 QQQQQQ", user);
        createGrant("T32 RRRRRR", user);
        createGrant("P50 UUUUUU", user);
        createGrant("R01 CCCCCC", user);
        createGrant("N01 TTTTTT", user);
        createGrant("P50 CCCCCC", user);
        createGrant("R01 DDDDDD", user);
        createGrant("P30 VVVVVV", user);
        createGrant("K24 SSSSSS", user);
        createGrant("R01 RRRRRR", user);
        createGrant("U01 BBBBBB", user);
        createGrant("K23 BBBBBB", user);
        createGrant("T32 XXXXXX", user);
        createGrant("U54 EB007958", user);
        createGrant("T32 HD094687", user);
        createGrant("R01 HL153178", user);
        createGrant("R21 NS127076", user);
        createGrant("R01 HL139543", user);
        createGrant("U54 CA268083", user);
        createGrant("UL1 TR003098", user);
        createGrant("R01 AI145435", user);
        createGrant("T32 HD094687", user);
        createGrant("R01 CA204345", user);
        createGrant("T32 GM066691", user);
        createGrant("R01 AG054004", user);
        createGrant("T32 MH109436", user);
        createGrant("UM1 AI068613", user);
        createGrant("R01 CA121113", user);
        createGrant("R01 NS082338", user);
        createGrant("N01 HC095168", user);
        createGrant("K23 DK124515", user);
        createGrant("U01 HL156056", user);
        createGrant("R01 HD086026", user);

        String checkableAwardNumber = "R01 AAAAAA";
        Grant checkableGrant = createGrant(checkableAwardNumber, user);

        grantSelector.setFilter(RSQL.equals("awardNumber", checkableAwardNumber));
        String testGrantId = passClient.streamObjects(grantSelector).findFirst().orElseThrow().getId();
        assertEquals(checkableGrant.getId(), testGrantId);

    }

}
