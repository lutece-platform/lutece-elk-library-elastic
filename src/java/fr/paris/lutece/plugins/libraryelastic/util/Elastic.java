/*
 * Copyright (c) 2002-2021, City of Paris
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 *  1. Redistributions of source code must retain the above copyright notice
 *     and the following disclaimer.
 *
 *  2. Redistributions in binary form must reproduce the above copyright notice
 *     and the following disclaimer in the documentation and/or other materials
 *     provided with the distribution.
 *
 *  3. Neither the name of 'Mairie de Paris' nor 'Lutece' nor the names of its
 *     contributors may be used to endorse or promote products derived from
 *     this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDERS OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 *
 * License 1.0
 */
package fr.paris.lutece.plugins.libraryelastic.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import fr.paris.lutece.plugins.libraryelastic.business.bulk.BulkRequest;
import fr.paris.lutece.plugins.libraryelastic.business.search.SearchRequest;
import fr.paris.lutece.plugins.libraryelastic.business.suggest.AbstractSuggestRequest;
import fr.paris.lutece.util.httpaccess.HttpAccessException;
import fr.paris.lutece.util.httpaccess.InvalidResponseStatus;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.hc.core5.http.HttpStatus;

/**
 * Elastic
 */
public class Elastic
{
    private static final Logger LOGGER = LogManager.getLogger( );
    /**
     * Receives the identifiers read by {@link Elastic#scanIds(String, String, IdPredicate)}
     */
    @FunctionalInterface
    public interface IdPredicate
    {
        /**
         * @param strId
         *            The identifier of a document
         * @return false to stop the reading
         * @throws ElasticClientException
         *             If the documents read cannot be processed: the reading stops with this error
         */
        boolean test( String strId ) throws ElasticClientException;
    }

    private static final Pattern PATTERN_ERROR_TYPE = Pattern.compile( "\"type\"\\s*:\\s*\"([a-z_]{1,80})\"" );
    private static ObjectMapper _mapper = new ObjectMapper( ).registerModule( new JavaTimeModule( ) );
    private ElasticConnexion _connexion;
    private String _strServerUrl;

    private static final int DELETE_BY_QUERY_MAX_PASSES = 3;
    private static final long DELETE_BY_QUERY_PAUSE_MS = 200;
    private static final int SCAN_PAGE_SIZE = 10000;
    // renewed at each page: the time given to the caller to process the documents of one page
    private static final String SCAN_KEEP_ALIVE = "5m";
    private static final String ERROR_INDEX_NOT_FOUND = "index_not_found_exception";

    /**
     * Constructor
     * 
     * @param strServerUrl
     *            The Elastic server URL
     */
    public Elastic( String strServerUrl )
    {
        _strServerUrl = strServerUrl;
        _connexion = new ElasticConnexion( );
    }

    /**
     * Basic Authentification constructor
     * 
     * @param strServerUrl
     *            The Elastic server URL
     * @param strServerLogin
     *            Login
     * @param strServerPwd
     *            Password
     */
    public Elastic( String strServerUrl, String strServerLogin, String strServerPwd )
    {
        _strServerUrl = strServerUrl;
        _connexion = new ElasticConnexion( strServerLogin, strServerPwd );
    }

    /**
     * Create a document of given type into a given index
     * 
     * @param strIndex
     *            The index
     * @param object
     *            The document
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String create( String strIndex, Object object ) throws ElasticClientException
    {
        return create( strIndex, StringUtils.EMPTY, object );
    }

    /**
     * Create a document of given type into a given index at the given id
     * 
     * @param strIndex
     *            The index
     * @param strId
     *            The document id
     * @param object
     *            The document
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String create( String strIndex, String strId, Object object ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strJSON;

            if ( object instanceof String )
            {
                strJSON = (String) object;
            }
            else
            {
                strJSON = _mapper.writeValueAsString( object );
            }

            String strURI = getURI( strIndex ) + "_doc" + Constants.URL_PATH_SEPARATOR + strId;
            strResponse = _connexion.POST( strURI, strJSON );
        }
        catch( JsonProcessingException | HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error creating object : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * perform a bulk indexing of documents : this is used for indexing thousand doc with one HTTP call
     * 
     * @param strIndex
     *            the elk index name
     * @param bulkRequest
     *            the bulkRequest
     * @return the reponse of Elk server
     * @throws ElasticClientException
     */
    public String createByBulk( String strIndex, BulkRequest bulkRequest ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strURI = getURI( strIndex ) + Constants.PATH_QUERY_BULK;
            String strBulkBody = bulkRequest.getBulkBody( _mapper );
            strResponse = _connexion.POST( strURI, strBulkBody );
        }
        catch( JsonProcessingException | HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error processing bulking request : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * Delete a given index
     * 
     * @param strIndex
     *            The index
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String deleteIndex( String strIndex ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strURI = getURI( strIndex );
            strResponse = _connexion.DELETE( strURI );
        }
        catch( HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error deleting index : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * Delete a document based on its id in the index
     * 
     * @param strIndex
     *            The index
     * @param strId
     *            The id
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String deleteDocument( String strIndex, String strId ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strURI = getURI( strIndex ) + "_doc" + Constants.URL_PATH_SEPARATOR + strId;
            strResponse = _connexion.DELETE( strURI );
        }
        catch( HttpAccessException ex )
        {
            if ( isIndexNotFound( ex ) )
            {
                // no index, hence no document to delete
                return StringUtils.EMPTY;
            }
            throw new ElasticClientException( "ElasticLibrary : Error deleting document : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * Delete a documents by Query
     * 
     * @param strIndex
     *            The index
     * @param strQuery
     *            The Query
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String deleteByQuery( String strIndex, String strQuery ) throws ElasticClientException
    {
        // conflicts=proceed: a document written by a concurrent indexing no longer aborts the whole request (409),
        // it is counted in version_conflicts and deleted by the next pass; refresh=true so that the next pass sees it
        String strURI = getURI( strIndex ) + Constants.PATH_QUERY_DELETE_BY_QUERY + Constants.PARAMS_DELETE_BY_QUERY;
        String strResponse = StringUtils.EMPTY;
        long lConflicts = 0;
        for ( int nPass = 1; nPass <= DELETE_BY_QUERY_MAX_PASSES; nPass++ )
        {
            try
            {
                if ( nPass == 1 )
                {
                    // the query only finds the documents already visible to a search: without it, the ones written in the last second stay
                    _connexion.POST( getURI( strIndex ) + Constants.PATH_QUERY_REFRESH, StringUtils.EMPTY );
                }
                strResponse = _connexion.POST( strURI, strQuery );
            }
            catch( HttpAccessException ex )
            {
                if ( isIndexNotFound( ex ) )
                {
                    // no index, hence no document to delete
                    return StringUtils.EMPTY;
                }
                throw new ElasticClientException( "ElasticLibrary : Error deleting by query : " + reason( ex ), ex );
            }
            lConflicts = getVersionConflicts( strResponse );
            if ( lConflicts == 0 )
            {
                return strResponse;
            }
            pauseBeforeNextPass( nPass );
        }
        throw new ElasticClientException( "ElasticLibrary : Error deleting by query : " + lConflicts + " document(s) still in version_conflicts after "
                + DELETE_BY_QUERY_MAX_PASSES + " passes", null );
    }

    /**
     * Gives the reason of a failure without the message of the exception, which holds the URL and may hold the answer of the server or the document
     *
     * @param ex
     *            the error of the call, given as the cause of the exception thrown
     * @return the HTTP status with the type of the error given by the server (a fixed word, not its text), or the classes of the error and of its first cause
     */
    private static String reason( Exception ex )
    {
        if ( ex instanceof InvalidResponseStatus )
        {
            InvalidResponseStatus status = (InvalidResponseStatus) ex;
            Matcher type = PATTERN_ERROR_TYPE.matcher( status.getResponseBody( ) == null ? "" : status.getResponseBody( ) );

            return "HTTP status " + status.getResponseStatus( ) + ( type.find( ) ? " (" + type.group( 1 ) + ")" : "" );
        }

        Throwable root = ex;

        while ( root.getCause( ) != null && root.getCause( ) != root )
        {
            root = root.getCause( );
        }

        return ex.getClass( ).getSimpleName( ) + ( root == ex ? "" : ", caused by " + root.getClass( ).getName( ) );
    }

    /**
     * Tells whether Elastic answered that the index does not exist (never indexed yet, or removed). Any other error, another 404 included, is not
     * concerned.
     *
     * @param ex
     *            the error of the call
     * @return true if the index does not exist
     */
    private static boolean isIndexNotFound( HttpAccessException ex )
    {
        return ex instanceof InvalidResponseStatus && ( (InvalidResponseStatus) ex ).getResponseStatus( ) == HttpStatus.SC_NOT_FOUND
                && StringUtils.contains( ( (InvalidResponseStatus) ex ).getResponseBody( ), ERROR_INDEX_NOT_FOUND );
    }

    /**
     * Leaves a concurrent indexing the time to finish its writes before the next _delete_by_query pass
     *
     * @param nPass
     *            the pass just done
     */
    private static void pauseBeforeNextPass( int nPass )
    {
        if ( nPass < DELETE_BY_QUERY_MAX_PASSES )
        {
            try
            {
                Thread.sleep( DELETE_BY_QUERY_PAUSE_MS * nPass );
            }
            catch( InterruptedException e )
            {
                Thread.currentThread( ).interrupt( );
            }
        }
    }

    /**
     * Number of documents a _delete_by_query could not delete because they were modified meanwhile
     *
     * @param strResponse
     *            the JSON response of _delete_by_query
     * @return the value of version_conflicts, 0 when absent or unreadable
     */
    private static long getVersionConflicts( String strResponse )
    {
        try
        {
            JsonNode node = new ObjectMapper( ).readTree( strResponse );
            return ( node != null ) ? node.path( "version_conflicts" ).asLong( 0 ) : 0;
        }
        catch( JsonProcessingException e )
        {
            return 0;
        }
    }

    /**
     * Partial Updates to Documents
     * 
     * @param strIndex
     *            The index
     * @param strId
     *            The document id
     * @param object
     *            The document
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */

    public String partialUpdate( String strIndex, String strId, Object object ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strJSON;
            if ( object instanceof String )
            {
                strJSON = (String) object;
            }
            else
            {
                strJSON = _mapper.writeValueAsString( object );
            }

            String json = buildJsonToPartialUpdate( strJSON );

            String strURI = getURI( strIndex ) + Constants.PATH_QUERY_UPDATE + Constants.URL_PATH_SEPARATOR + strId;
            strResponse = _connexion.POST( strURI, json );
        }
        catch( JsonProcessingException | HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error updating by query : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * Check if a given index exists
     * 
     * @param strIndex
     *            The index
     * @return if th index exists
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public boolean isExists( String strIndex ) throws ElasticClientException
    {
        try
        {
            String strURI = getURI( strIndex );
            _connexion.GET( strURI );
        }
        catch( InvalidResponseStatus ex )
        {
            if ( ex.getResponseStatus( ) == HttpStatus.SC_NOT_FOUND )
            {
                return false;
            }
            throw new ElasticClientException( "ElasticLibrary : Error getting index : " + reason( ex ), ex );
        }
        catch( HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error getting index : " + reason( ex ), ex );
        }
        return true;
    }

    /**
     * Search a document of given type into a given index
     * 
     * @param strIndex
     *            The index
     * @param search
     *            search request
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String search( String strIndex, SearchRequest search ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strJSON = _mapper.writeValueAsString( search.mapToNode( ) );
            String strURI = getURI( strIndex ) + Constants.PATH_QUERY_SEARCH;
            strResponse = _connexion.POST( strURI, strJSON );
        }
        catch( JsonProcessingException | HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error searching object : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * Search
     * 
     * @param strIndex
     *            The index
     * @param strSearchRequest
     *            search request
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String search( String strIndex, String searchRequest ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strURI = getURI( strIndex ) + Constants.PATH_QUERY_SEARCH;
            strResponse = _connexion.POST( strURI, searchRequest );
        }
        catch( HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error searching object : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * Read the identifiers of all the documents that match a query, whatever their number, on a frozen view of the index (point in time, Elasticsearch 7.12 or
     * later; a server without it answers with an error). The documents already written are made visible to the search before.
     * 
     * @param strIndex
     *            The index
     * @param strQuery
     *            The query as JSON, for example {"match_all":{}}
     * @param predicate
     *            Receives each identifier, and returns false to stop
     * @return true if all the identifiers were read, false if the predicate stopped. Without the index, there is no document: true.
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic, or if a part of the index cannot be read
     */
    public boolean scanIds( String strIndex, String strQuery, IdPredicate predicate ) throws ElasticClientException
    {
        String strPointInTime = null;
        boolean bPageRead = false;
        try
        {
            _connexion.POST( getURI( strIndex ) + Constants.PATH_QUERY_REFRESH, StringUtils.EMPTY );
            strPointInTime = _mapper.readTree( _connexion
                    .POST( getURI( strIndex ) + Constants.PATH_QUERY_POINT_IN_TIME + Constants.PARAM_KEEP_ALIVE + SCAN_KEEP_ALIVE, StringUtils.EMPTY ) )
                    .path( "id" ).asText( );
            ObjectNode search = _mapper.createObjectNode( ).put( "size", SCAN_PAGE_SIZE ).put( "_source", false ).put( "track_total_hits", false );
            search.set( "query", _mapper.readTree( strQuery ) );
            search.putArray( "sort" ).addObject( ).put( "_shard_doc", "asc" );

            while ( true )
            {
                search.putObject( "pit" ).put( "id", strPointInTime ).put( "keep_alive", SCAN_KEEP_ALIVE );
                JsonNode result = _mapper.readTree( _connexion.POST( getURI( StringUtils.EMPTY ) + Constants.PATH_QUERY_SEARCH, search.toString( ) ) );
                JsonNode hits = result.path( "hits" ).path( "hits" );
                bPageRead = true;

                // a partial answer must not be taken for the whole index
                if ( !hits.isArray( ) || result.path( "timed_out" ).asBoolean( ) || result.path( "_shards" ).path( "failed" ).asInt( ) > 0 )
                {
                    throw new ElasticClientException( "ElasticLibrary : Error reading the identifiers : the answer is not complete", null );
                }
                for ( JsonNode hit : hits )
                {
                    if ( !predicate.test( hit.path( Constants.ELK_ID ).asText( ) ) )
                    {
                        return false;
                    }
                }
                if ( hits.isEmpty( ) )
                {
                    return true;
                }
                search.set( "search_after", hits.get( hits.size( ) - 1 ).path( "sort" ) );
                strPointInTime = result.path( "pit_id" ).asText( strPointInTime );
            }
        }
        catch( HttpAccessException ex )
        {
            if ( isIndexNotFound( ex ) )
            {
                return true;
            }
            if ( !bPageRead && isReadingNotSupported( ex, strPointInTime != null ) )
            {
                throw new ElasticNotSupportedException( "ElasticLibrary : The server does not know the reading of the identifiers : " + reason( ex ), ex );
            }
            throw new ElasticClientException( "ElasticLibrary : Error reading the identifiers : " + reason( ex ), ex );
        }
        catch( JsonProcessingException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error reading the identifiers : " + reason( ex ), ex );
        }
        finally
        {
            closePointInTime( strPointInTime );
        }
    }

    /**
     * Tell whether the server does not know the reading of the identifiers. A view lost during the reading (server restarted, view expired) is not this case.
     * 
     * @param ex
     *            The failure, before the first page is read
     * @param bViewOpen
     *            true if the view is open: Elasticsearch 7.10 and 7.11 open it, then refuse the sort
     * @return true if the server does not know it
     */
    private static boolean isReadingNotSupported( HttpAccessException ex, boolean bViewOpen )
    {
        if ( !( ex instanceof InvalidResponseStatus ) )
        {
            return false;
        }
        int nStatus = ( (InvalidResponseStatus) ex ).getResponseStatus( );
        return nStatus == HttpStatus.SC_BAD_REQUEST
                || ( !bViewOpen && ( nStatus == HttpStatus.SC_NOT_FOUND || nStatus == HttpStatus.SC_METHOD_NOT_ALLOWED ) );
    }

    /**
     * Release the frozen view of an index. Without this call, or when it fails, the server releases it when it expires.
     * 
     * @param strPointInTime
     *            The identifier of the view, may be null
     */
    private void closePointInTime( String strPointInTime )
    {
        if ( StringUtils.isNotEmpty( strPointInTime ) )
        {
            try
            {
                _connexion.DELETE( getURI( StringUtils.EMPTY ) + Constants.PATH_QUERY_POINT_IN_TIME,
                        _mapper.createObjectNode( ).put( "id", strPointInTime ).toString( ) );
            }
            catch( HttpAccessException ex )
            {
                LOGGER.debug( "The view of the index is not released, it expires in {} : {}", SCAN_KEEP_ALIVE, reason( ex ) );
            }
        }
    }

    /**
     * Update the mappings of an existing index
     * 
     * @param strIndex
     *            The index
     * @param strJsonMappings
     *            The mappings, as for {@link #createMappings(String, String)}
     * @throws ElasticClientException
     *             If Elastic refuses them: the type of an existing field cannot be changed
     */
    public void updateMappings( String strIndex, String strJsonMappings ) throws ElasticClientException
    {
        try
        {
            _connexion.PUT( getURI( strIndex ) + Constants.PATH_QUERY_MAPPING, _mapper.readTree( strJsonMappings ).path( "mappings" ).toString( ) );
        }
        catch( JsonProcessingException | HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error updating the mappings : " + reason( ex ), ex );
        }
    }

    /**
     * suggest a list of document of given type into a given index The suggest is done with a _search request with size set to 0 to avoid fetch in 'hits' so be
     * careful with the JSON result
     * 
     * @param strIndex
     *            The index
     * @param suggest
     *            suggest request
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String suggest( String strIndex, AbstractSuggestRequest suggest ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            SearchRequest search = new SearchRequest( );
            search.setSize( 0 );
            search.setSearchQuery( suggest );
            String strJSON = _mapper.writeValueAsString( search.mapToNode( ) );
            String strURI = getURI( strIndex ) + Constants.PATH_QUERY_SEARCH;
            strResponse = _connexion.POST( strURI, strJSON );
        }
        catch( JsonProcessingException | HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error suggesting object : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * suggest a list of document of given type into a given index The suggest is done with a _search request with size set to 0 to avoid fetch in 'hits' so be
     * careful with the JSON result
     * 
     * @param strIndex
     *            The index
     * @param strJSON
     *            suggest request
     * @return The JSON response from Elastic
     * @throws ElasticClientException
     *             If a problem occurs connecting Elastic
     */
    public String suggest( String strIndex, String strJSON ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strURI = getURI( strIndex ) + Constants.PATH_QUERY_SEARCH;
            strResponse = _connexion.POST( strURI, strJSON );
        }
        catch( HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error suggesting object : " + reason( ex ), ex );
        }
        return strResponse;
    }

    /**
     * 
     * @param strIndex
     * @param strJsonMappings
     * @return
     * @throws ElasticClientException
     */
    public String createMappings( String strIndex, String strJsonMappings ) throws ElasticClientException
    {
        String strResponse = StringUtils.EMPTY;
        try
        {
            String strURI = getURI( strIndex );
            strResponse = _connexion.PUT( strURI, strJsonMappings );
        }
        catch( HttpAccessException ex )
        {
            throw new ElasticClientException( "ElasticLibrary : Error creating mappings : " + reason( ex ), ex );
        }
        return strResponse;

    }

    /**
     * Build the URI of a given index
     * 
     * @param strIndex
     *            The index name
     * @return The URI
     */
    private String getURI( String strIndex )
    {
        String strURI = _strServerUrl;
        strURI = ( strURI.endsWith( Constants.URL_PATH_SEPARATOR ) ) ? strURI : strURI + Constants.URL_PATH_SEPARATOR;
        if ( StringUtils.isNotEmpty( strIndex ) )
        {
            strURI = ( ( strIndex.endsWith( Constants.URL_PATH_SEPARATOR ) ) ? strURI + strIndex : strURI + strIndex + Constants.URL_PATH_SEPARATOR );
        }

        return strURI;
    }

    /**
     * Build Json to partial update
     * 
     * @param strJson
     *            The json
     * @return json
     */
    private String buildJsonToPartialUpdate( String strJson )
    {

        StringBuilder sbuilder = new StringBuilder( );
        sbuilder.append( "{ \"doc\" : " );
        sbuilder.append( strJson );
        sbuilder.append( "}" );

        return sbuilder.toString( );
    }
}
